import sqlite3
import sys
import tempfile
import unittest
from pathlib import Path

from starlette.applications import Starlette
from starlette.routing import Route
from starlette.testclient import TestClient

sys.path.insert(0, str(Path(__file__).parent / "app"))
import admin_api
import auth
import tool_registry


SCHEMA = """
CREATE TABLE users (id TEXT PRIMARY KEY, username TEXT UNIQUE NOT NULL,
    role TEXT NOT NULL, status TEXT NOT NULL, created_at TEXT NOT NULL);
CREATE TABLE auth_tokens (id INTEGER PRIMARY KEY, user_id TEXT NOT NULL,
    token_hash TEXT UNIQUE NOT NULL, created_at INTEGER NOT NULL,
    expires_at INTEGER, revoked_at INTEGER, scope TEXT NOT NULL);
"""


class Routes:
    def __init__(self):
        self.routes = []

    def custom_route(self, path, methods):
        def register(handler):
            self.routes.append(Route(path, handler, methods=methods))
            return handler
        return register


class ModelCatalogTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        path = str(Path(temp.name) / "models.db")

        def connect():
            db = sqlite3.connect(path)
            db.execute("PRAGMA foreign_keys = ON")
            return db

        self.connect = connect
        with connect() as db:
            db.executescript(SCHEMA)
            tool_registry.init_schema(db)
            for uid, role in (("admin", "admin"), ("a", "user"), ("b", "user")):
                db.execute(
                    "INSERT INTO users VALUES (?, ?, ?, 'active', 'test')",
                    (uid, uid, role),
                )
            self.tokens = {uid: auth.issue_token(db, uid) for uid in ("admin", "a", "b")}
            self.tokens["mcp"] = auth.issue_token(db, "admin", scope="mcp")
        routes = Routes()
        self.token = None
        admin_api.install_routes(routes, connect, lambda: self.token)
        self.client = TestClient(Starlette(routes=routes.routes))
        self.addCleanup(self.client.close)

    def call(self, who, method, path, **kwargs):
        self.token = self.tokens.get(who)
        return self.client.request(method, path, **kwargs)

    def test_admin_controls_shared_catalog_without_exposing_credentials(self):
        for who in ("a", "b"):
            empty = self.call(who, "GET", "/api/v1/models")
            self.assertEqual(empty.status_code, 200)
            self.assertEqual(empty.json(), {"revision": 0, "default_id": None, "models": []})
        self.assertEqual(self.call(None, "GET", "/api/v1/models").status_code, 401)
        self.assertEqual(self.call("mcp", "GET", "/api/v1/models").status_code, 403)
        self.assertEqual(self.call("a", "GET", "/api/v1/admin/models").status_code, 403)

        route = "/api/v1/admin/control"
        item = {"action": "model_upsert", "id": "test-model", "name": "Test model",
                "protocol": "openai_chat", "enabled": False, "expected_revision": 0}
        self.assertEqual(self.call("a", "POST", route, json=item).status_code, 403)
        self.assertEqual(self.call("mcp", "POST", route, json=item).status_code, 403)
        self.assertEqual(self.call("admin", "POST", route, json=item).status_code, 200)
        self.assertEqual(self.call("a", "GET", "/api/v1/models").json()["models"], [])
        self.assertEqual(
            self.call("admin", "GET", "/api/v1/admin/models").json()["models"][0]["id"],
            "test-model",
        )
        self.assertEqual(self.call(
            "admin", "POST", route, json={"action": "model_default", "id": "test-model",
                                          "expected_revision": 1}
        ).status_code, 400)
        self.assertEqual(self.call(
            "admin", "POST", route, json={"action": "model_enabled",
                                          "id": "test-model", "enabled": True,
                                          "expected_revision": 1}
        ).status_code, 200)
        self.assertEqual(self.call(
            "admin", "POST", route, json={"action": "model_default", "id": "test-model",
                                          "expected_revision": 2}
        ).status_code, 200)
        for who in ("a", "b"):
            catalog = self.call(who, "GET", "/api/v1/models").json()
            self.assertEqual(catalog["revision"], 3)
            self.assertEqual(catalog["default_id"], "test-model")
            self.assertEqual(len(catalog["models"]), 1)
            self.assertEqual(catalog["models"][0]["provider"], "teamorouter")
        self.assertEqual(self.call("admin", "POST", route, json=item).status_code, 409)
        rejected = dict(item, api_key="sk-should-never-be-stored")
        self.assertEqual(self.call("admin", "POST", route, json=rejected).status_code, 400)
        self.assertEqual(self.call("a", "GET", "/api/v1/models").json()["revision"], 3)
        with self.connect() as db:
            self.assertNotIn("sk-should-never-be-stored", str(db.execute(
                "SELECT * FROM model_catalog"
            ).fetchall()))

    def test_disabling_default_clears_default_for_every_account(self):
        route = "/api/v1/admin/control"
        item = {"action": "model_upsert", "id": "test-model", "name": "Test model",
                "protocol": "anthropic_messages", "enabled": True,
                "expected_revision": 0}
        self.assertEqual(self.call("admin", "POST", route, json=item).status_code, 200)
        self.assertEqual(self.call(
            "admin", "POST", route, json={"action": "model_default", "id": "test-model",
                                          "expected_revision": 1}
        ).status_code, 200)
        self.assertEqual(self.call(
            "admin", "POST", route, json={"action": "model_enabled",
                                          "id": "test-model", "enabled": False,
                                          "expected_revision": 2}
        ).status_code, 200)
        catalog = self.call("b", "GET", "/api/v1/models").json()
        self.assertEqual(catalog["default_id"], None)
        self.assertEqual(catalog["models"], [])


if __name__ == "__main__":
    unittest.main()

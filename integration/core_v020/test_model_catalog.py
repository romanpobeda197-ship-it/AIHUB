import json
import sqlite3
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import httpx
from starlette.applications import Starlette
from starlette.routing import Route
from starlette.testclient import TestClient

sys.path.insert(0, str(Path(__file__).parent / "app"))
import admin_api
import auth
import configure_model_tiers
import model_gateway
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
            self.assertEqual(empty.json(), {"revision": 0, "default_id": None, "routing": True, "models": [], "work_documents": True, "work_canvas": True})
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

    def enable_chat_model(self):
        route = "/api/v1/admin/control"
        self.assertEqual(self.call("admin", "POST", route, json={
            "action": "model_upsert", "id": "test-model", "name": "Test",
            "protocol": "openai_chat", "enabled": True, "expected_revision": 0,
        }).status_code, 200)
        self.assertEqual(self.call("admin", "POST", route, json={
            "action": "model_default", "id": "test-model", "expected_revision": 1,
        }).status_code, 200)

    def test_gateway_streams_function_calls_with_server_key_and_checks_catalog(self):
        self.enable_chat_model()
        requests = []
        stream = b'data: {"choices":[{"delta":{"tool_calls":[]}}]}\n\ndata: [DONE]\n\n'

        def provider(request):
            requests.append(request)
            return httpx.Response(200, content=stream, headers={"Content-Type": "text/event-stream"})

        payload = {
            "stream": True,
            "max_tokens": 9999,
            "messages": [
                {"role": "assistant", "tool_calls": [{"id": "call", "type": "function",
                  "function": {"name": "memory_search", "arguments": "{}"}}]},
                {"role": "tool", "tool_call_id": "call", "content": "result"},
            ],
            "tools": [{"type": "function", "function": {"name": "memory_search", "parameters": {}}}],
        }
        route = model_gateway.CHAT_PATH
        with patch.dict("os.environ", {"TEAMOROUTER_API_KEY": "test-provider-key"}), patch.object(
            model_gateway, "_provider_client",
            side_effect=lambda: httpx.AsyncClient(transport=httpx.MockTransport(provider)),
        ):
            self.assertEqual(self.call(None, "POST", route, json=payload).status_code, 401)
            self.assertEqual(self.call("mcp", "POST", route, json=payload).status_code, 403)
            self.assertEqual(self.call("b", "POST", route, json=dict(payload, model="other")).status_code, 404)
            self.assertEqual(self.call("b", "POST", route, json=dict(payload, n=5)).status_code, 400)
            result = self.call("b", "POST", route, json=payload)

        self.assertEqual(result.status_code, 200)
        self.assertEqual(result.content, stream)
        self.assertEqual(len(requests), 1)
        request = requests[0]
        self.assertEqual(str(request.url), model_gateway.UPSTREAM_URL)
        self.assertEqual(request.headers["Authorization"], "Bearer test-provider-key")
        body = json.loads(request.content)
        self.assertEqual(body["model"], "test-model")
        self.assertEqual(body["max_tokens"], model_gateway.MAX_OUTPUT_TOKENS)
        self.assertEqual(body["tools"], payload["tools"])
        self.assertEqual(body["messages"], payload["messages"])

    def configure_routing(self, model_id, role, *, tools=True, efforts=()):
        route = "/api/v1/admin/control"
        revision = self.call("admin", "GET", "/api/v1/admin/models").json()["revision"]
        self.assertEqual(self.call("admin", "POST", route, json={
            "action": "model_upsert", "id": model_id, "name": model_id,
            "protocol": "openai_chat", "enabled": True, "expected_revision": revision,
        }).status_code, 200)
        fields = {
            "action": "model_routing", "id": model_id, "routing_role": role,
            "supports_tools": tools, "reasoning_efforts": list(efforts), "expected_revision": revision + 1,
        }
        self.assertEqual(self.call("a", "POST", route, json=fields).status_code, 403)
        self.assertEqual(self.call("admin", "POST", route, json=fields).status_code, 200)

    def test_auto_routes_by_work_tools_context_and_reasoning(self):
        self.enable_chat_model()
        self.configure_routing("cheap", "economy", tools=False, efforts=("low",))
        self.configure_routing("medium", "balanced", efforts=("medium",))
        self.configure_routing("strong", "work", efforts=("low", "high"))
        payload = {"model": "kaithub:auto", "messages": [{"role": "user", "content": "hello"}]}
        forwarded = []

        def provider(request):
            body = json.loads(request.content)
            forwarded.append(body)
            return httpx.Response(200, json={"choices": []})

        with patch.dict("os.environ", {"TEAMOROUTER_API_KEY": "test-provider-key"}), patch.object(
            model_gateway, "_provider_client",
            side_effect=lambda: httpx.AsyncClient(transport=httpx.MockTransport(provider)),
        ):
            scenarios = (
                ({}, "cheap", 1024, None),
                ({"reasoning_effort": "low"}, "cheap", 1024, "low"),
                ({"kaithub_work": True}, "strong", 2048, None),
                ({"reasoning_effort": "high"}, "strong", 2048, "high"),
                ({"reasoning_effort": "medium"}, "medium", 2048, "medium"),
                ({"tools": [{"type": "function", "function": {"name": "lookup"}}]}, "medium", 2048, None),
                ({"messages": [{"role": "user", "content": "я" * 13000}]}, "medium", 2048, None),
                ({"model": "test-model", "reasoning_effort": "high"}, "test-model", 2048, None),
            )
            for options, model, limit, effort in scenarios:
                with self.subTest(model=model, fields=tuple(options)):
                    reply = self.call("a", "POST", model_gateway.CHAT_PATH, json=dict(payload, **options))
                    self.assertEqual(reply.status_code, 200)
                    body = forwarded[-1]
                    self.assertEqual((body["model"], body["max_tokens"], body.get("reasoning_effort")),
                                     (model, limit, effort))
                    self.assertNotIn("kaithub_work", body)

    def test_initial_tiers_can_be_reassigned_by_owner(self):
        self.enable_chat_model()
        with self.connect() as db:
            configure_model_tiers.configure(db)
            before = db.total_changes
            configure_model_tiers.configure(db)
            self.assertEqual(db.total_changes, before)
        catalog = self.call("admin", "GET", "/api/v1/admin/models").json()
        self.assertEqual(catalog["default_id"], "test-model")
        initial = {model["routing_role"]: model["id"] for model in catalog["models"]}
        self.assertEqual(initial["economy"], "gemini-4-hydrogen-free")
        self.assertEqual(initial["balanced"], "claude-sonnet-5-6")
        self.assertEqual(initial["work"], "gpt-6.2-astra")
        update = {
            "action": "model_routing", "id": initial["balanced"], "routing_role": "economy",
            "expected_revision": catalog["revision"], "supports_tools": True, "reasoning_efforts": [],
        }
        self.assertEqual(self.call("a", "POST", "/api/v1/admin/control", json=update).status_code, 403)
        self.assertEqual(self.call("admin", "POST", "/api/v1/admin/control", json=update).status_code, 200)
        catalog = self.call("a", "GET", "/api/v1/models").json()
        updated = {model["routing_role"]: model["id"] for model in catalog["models"]}
        self.assertEqual(updated["economy"], initial["balanced"])
        self.assertEqual(updated["balanced"], initial["economy"])
        self.assertEqual(updated["work"], initial["work"])

    def test_manual_backup_requires_opt_in_and_reserves_another_call(self):
        self.enable_chat_model()
        self.configure_routing("backup", "fallback")
        models = []

        def provider(request):
            model = json.loads(request.content)["model"]
            models.append(model)
            if model == "test-model":
                return httpx.Response(503)
            return httpx.Response(200, json={"choices": []})

        payload = {"model": "test-model", "messages": [{"role": "user", "content": "hello"}]}
        with patch.dict("os.environ", {"TEAMOROUTER_API_KEY": "test-provider-key"}), patch.object(
            model_gateway, "_provider_client",
            side_effect=lambda: httpx.AsyncClient(transport=httpx.MockTransport(provider)),
        ):
            self.assertEqual(self.call("a", "POST", model_gateway.CHAT_PATH, json=payload).status_code, 502)
            self.assertEqual(models, ["test-model"])
            allowed = dict(payload, kaithub_fallback=True)
            self.assertEqual(self.call("a", "POST", model_gateway.CHAT_PATH, json=allowed).status_code, 200)
        self.assertEqual(models, ["test-model", "test-model", "backup"])
        with self.connect() as db:
            self.assertEqual(db.execute("SELECT calls FROM model_chat_daily WHERE user_id = 'a'").fetchone()[0], 3)

    def test_failed_provider_call_counts_and_limits_are_per_account_and_shared(self):
        self.enable_chat_model()
        payload = {"messages": [{"role": "user", "content": "hello"}]}
        route = model_gateway.CHAT_PATH
        attempts = 0

        def provider(request):
            nonlocal attempts
            attempts += 1
            if attempts == 1:
                return httpx.Response(302, headers={"Location": "https://example.invalid"})
            return httpx.Response(200, json={"choices": []})

        with patch.dict("os.environ", {"TEAMOROUTER_API_KEY": ""}):
            self.assertEqual(self.call("a", "POST", route, json=payload).status_code, 503)
        limits = {"action": "model_limits", "account": 1, "global": 2, "expected_revision": 2}
        self.assertEqual(self.call("a", "POST", "/api/v1/admin/control", json=limits).status_code, 403)
        self.assertEqual(self.call("admin", "POST", "/api/v1/admin/control", json=limits).status_code, 200)
        with patch.dict("os.environ", {"TEAMOROUTER_API_KEY": "test-provider-key"}), patch.object(
            model_gateway, "_provider_client",
            side_effect=lambda: httpx.AsyncClient(transport=httpx.MockTransport(provider)),
        ):
            self.assertEqual(self.call("a", "POST", route, json=payload).status_code, 502)
            account_reply = self.call("a", "POST", route, json=payload)
            self.assertEqual(self.call("b", "POST", route, json=payload).json(), {"choices": []})
            global_reply = self.call("admin", "POST", route, json=payload)
        self.assertEqual(attempts, 2)
        for reply, scope, limit in ((account_reply, "account", 1), (global_reply, "global", 2)):
            self.assertEqual(reply.status_code, 429)
            error = reply.json()["error"]
            self.assertEqual(error["code"], f"{scope}_daily_limit")
            self.assertEqual((error["used"], error["limit"]), (limit, limit))
            self.assertEqual(error["reset_at"] % 86400, 0)
            self.assertGreater(error["retry_after"], 0)
            self.assertEqual(reply.headers["Retry-After"], str(error["retry_after"]))

    def test_owner_can_raise_limits_and_provider_reports_its_own_limit(self):
        self.enable_chat_model()
        catalog = self.call("admin", "GET", "/api/v1/admin/models").json()
        self.assertEqual(catalog["daily_limits"], {"account": 20, "global": 100})
        self.assertEqual(catalog["daily_limit_caps"], {"account": 200, "global": 1000})
        limits = {"action": "model_limits", "account": 200, "global": 1000,
                  "expected_revision": catalog["revision"]}
        route = "/api/v1/admin/control"
        self.assertEqual(self.call("a", "POST", route, json=limits).status_code, 403)
        self.assertEqual(self.call("admin", "POST", route, json=dict(limits, **{"global": 1001})).status_code, 400)
        self.assertEqual(self.call("admin", "POST", route, json=limits).status_code, 200)

        def provider(request):
            return httpx.Response(429, headers={"Retry-After": "45"}, text="private provider details")

        with patch.dict("os.environ", {"TEAMOROUTER_API_KEY": "test-provider-key"}), patch.object(
            model_gateway, "_provider_client",
            side_effect=lambda: httpx.AsyncClient(transport=httpx.MockTransport(provider)),
        ):
            payload = {"messages": [{"role": "user", "content": "hello"}]}
            reply = self.call("admin", "POST", model_gateway.CHAT_PATH, json=payload)
        self.assertEqual(reply.status_code, 429)
        self.assertEqual(reply.headers["Retry-After"], "45")
        self.assertEqual(reply.json()["error"], {
            "message": "Provider is temporarily limiting requests",
            "code": "provider_rate_limit",
            "retry_after": 45,
        })


if __name__ == "__main__":
    unittest.main()

import os
import sqlite3
import unittest
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest.mock import patch
from uuid import uuid4

from starlette.testclient import TestClient

import auth


class ChatHistoryTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.temp = TemporaryDirectory()
        cls.addClassCleanup(cls.temp.cleanup)
        path = str(Path(cls.temp.name) / "core.db")
        with sqlite3.connect(path) as db:
            db.executescript("""
                CREATE TABLE users (
                    id TEXT PRIMARY KEY, username TEXT, role TEXT, status TEXT
                );
                CREATE TABLE auth_tokens (
                    token_hash TEXT PRIMARY KEY, user_id TEXT, created_at INTEGER,
                    expires_at INTEGER, revoked_at INTEGER, scope TEXT
                );
                INSERT INTO users VALUES ('a', 'first', 'user', 'active');
                INSERT INTO users VALUES ('b', 'second', 'admin', 'active');
            """)
            cls.first = auth.issue_token(db, "a")
            cls.second = auth.issue_token(db, "b")
            cls.mcp = auth.issue_token(db, "a", scope="mcp")
        env = patch.dict(os.environ, {"AIHUB_DB": path})
        env.start()
        cls.addClassCleanup(env.stop)
        import server_v020
        cls.client = TestClient(server_v020.app, base_url="http://localhost")
        cls.addClassCleanup(cls.client.close)

    def request(self, method, path, token, **kwargs):
        return self.client.request(
            method, "/api/v1/chats" + path,
            headers={"Authorization": f"Bearer {token}"},
            **kwargs,
        )

    def put(self, chat_id, conversation, revision, token=None):
        return self.request("PUT", f"/{chat_id}", token or self.first, json={
            "expected_revision": revision,
            "conversation": conversation,
        })

    def test_reads_after_new_session_and_isolates_accounts(self):
        chat_id = str(uuid4())
        conversation = {"id": chat_id, "title": "Север", "messageNodes": [{"messages": []}]}
        saved = self.put(chat_id, conversation, 0)
        self.assertEqual(saved.status_code, 200, saved.text)
        with sqlite3.connect(os.environ["AIHUB_DB"]) as db:
            new_session = auth.issue_token(db, "a")
        found = self.request("GET", f"/{chat_id}", new_session)
        self.assertEqual(found.json()["conversation"], conversation)
        other_index = self.request("GET", "", self.second)
        self.assertEqual(other_index.json()["chats"], [])
        self.assertEqual(self.request("GET", f"/{chat_id}", self.second).status_code, 404)
        self.assertEqual(self.request("GET", "", self.mcp).status_code, 403)
        self.assertEqual(self.request("GET", "", "invalid").status_code, 401)
        changed_other = self.put(chat_id, dict(conversation, title="Другое"), 0, self.second)
        self.assertEqual(changed_other.status_code, 200)
        self.assertEqual(self.request("GET", f"/{chat_id}", self.first).json()["conversation"], conversation)

    def test_retries_conflicts_and_deletion(self):
        chat_id = str(uuid4())
        conversation = {"id": chat_id, "title": "Первый", "messageNodes": []}
        created = self.put(chat_id, conversation, 0).json()["revision"]
        self.assertEqual(self.put(chat_id, conversation, 0).json()["revision"], created)
        updated = self.put(chat_id, dict(conversation, title="Новый"), created).json()["revision"]
        self.assertGreater(updated, created)
        self.assertEqual(self.put(chat_id, conversation, created).status_code, 409)
        deleted = self.put(chat_id, None, updated).json()["revision"]
        self.assertEqual(self.put(chat_id, None, updated).json()["revision"], deleted)
        self.assertEqual(self.put(chat_id, conversation, updated).status_code, 409)
        delta = self.request("GET", f"?after={updated}", self.first).json()
        self.assertEqual(delta["chats"], [{"id": chat_id, "revision": deleted, "deleted": True}])
        self.assertEqual(delta["cursor"], deleted)
        self.assertGreater(self.put(chat_id, conversation, deleted).json()["revision"], deleted)

    def test_invalid_and_oversize_payload(self):
        chat_id = str(uuid4())
        self.assertEqual(self.put(chat_id, {"id": chat_id}, 0).status_code, 400)
        self.assertEqual(self.put(chat_id, None, True).status_code, 400)
        self.assertEqual(self.request("GET", "?after=-1", self.first).status_code, 400)
        oversized = {"id": chat_id, "title": "x" * (2 * 1024 * 1024), "messageNodes": []}
        self.assertEqual(self.put(chat_id, oversized, 0).status_code, 413)


if __name__ == "__main__":
    unittest.main()

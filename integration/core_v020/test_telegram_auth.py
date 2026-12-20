import os
import sqlite3
import sys
import tempfile
import time
import unittest
from pathlib import Path
from unittest.mock import patch
from urllib.parse import parse_qs, urlsplit

import jwt
from cryptography.hazmat.primitives.asymmetric import rsa
from starlette.applications import Starlette
from starlette.routing import Route
from starlette.testclient import TestClient

sys.path.insert(0, str(Path(__file__).parent / "app"))
import auth
import telegram_auth


class _SigningKey:
    def __init__(self, key):
        self.key = key


class _Keys:
    def __init__(self, key, **_):
        self.key = key

    def get_signing_key_from_jwt(self, _):
        return _SigningKey(self.key)


class _Routes:
    def __init__(self):
        self.routes = []

    def custom_route(self, path, methods):
        def register(handler):
            self.routes.append(Route(path, handler, methods=methods))
            return handler
        return register


SCHEMA = """
CREATE TABLE users (id TEXT PRIMARY KEY, username TEXT UNIQUE NOT NULL,
    role TEXT NOT NULL, status TEXT NOT NULL, created_at TEXT NOT NULL);
CREATE TABLE user_identities (id INTEGER PRIMARY KEY, user_id TEXT NOT NULL,
    provider TEXT NOT NULL, provider_id TEXT NOT NULL, verified_at INTEGER NOT NULL,
    created_at INTEGER NOT NULL, UNIQUE(provider, provider_id));
CREATE TABLE auth_tokens (id INTEGER PRIMARY KEY, user_id TEXT NOT NULL,
    token_hash TEXT UNIQUE NOT NULL, created_at INTEGER NOT NULL,
    expires_at INTEGER, revoked_at INTEGER, scope TEXT NOT NULL);
"""


class TelegramAuthTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.path = str(Path(self.temp.name) / "core.db")
        with sqlite3.connect(self.path) as db:
            db.executescript(SCHEMA)

        def connect():
            return sqlite3.connect(self.path)

        self.connect = connect
        self.private = rsa.generate_private_key(public_exponent=65537, key_size=2048)
        env = patch.dict(os.environ, {
            "AIHUB_TELEGRAM_CLIENT_ID": "9245123430",
            "AIHUB_TELEGRAM_CLIENT_SECRET": "test-secret",
            "AIHUB_PUBLIC_ORIGIN": "https://aihub.nrtstudio.pro:9443",
        })
        env.start()
        self.addCleanup(env.stop)
        keys = patch.object(telegram_auth.jwt, "PyJWKClient", return_value=_Keys(self.private.public_key()))
        keys.start()
        self.addCleanup(keys.stop)
        routes = _Routes()
        telegram_auth.install_routes(routes, connect)
        self.client = TestClient(Starlette(routes=routes.routes))
        self.addCleanup(self.client.close)

    def begin(self):
        response = self.client.post(telegram_auth.START)
        self.assertEqual(response.status_code, 200)
        params = parse_qs(urlsplit(response.json()["authorization_url"]).query)
        self.assertEqual(params["redirect_uri"], ["https://aihub.nrtstudio.pro:9443" + telegram_auth.CALLBACK])
        self.assertEqual(params["scope"], ["openid profile"])
        return response.json(), params

    def signed_token(self, nonce):
        now = int(time.time())
        return jwt.encode({
            "iss": "https://oauth.telegram.org", "aud": "9245123430",
            "sub": "1234123412341234123", "id": 987654321,
            "nonce": nonce, "iat": now, "exp": now + 120,
        }, self.private, algorithm="RS256")

    def test_confirm_then_redeem_once(self):
        login, params = self.begin()
        poll = {"poll_token": login["poll_token"]}
        self.assertEqual(self.client.post(telegram_auth.EXCHANGE, json=poll).status_code, 202)
        with patch.object(telegram_auth, "_exchange_code", return_value=self.signed_token(params["nonce"][0])):
            callback = self.client.get(telegram_auth.CALLBACK, params={"state": params["state"][0], "code": "test"})
        self.assertEqual(callback.status_code, 200)
        self.assertNotIn("token", callback.text.lower())
        issued = self.client.post(telegram_auth.EXCHANGE, json=poll)
        self.assertEqual(issued.status_code, 200)
        with self.connect() as db:
            self.assertEqual(auth.authenticate(db, issued.json()["token"])["user_id"], issued.json()["user_id"])
            self.assertEqual(db.execute("SELECT provider_id FROM user_identities").fetchone()[0], "1234123412341234123")
        self.assertEqual(self.client.post(telegram_auth.EXCHANGE, json=poll).status_code, 410)
        self.assertEqual(self.client.get(telegram_auth.CALLBACK, params={"state": params["state"][0], "code": "test"}).status_code, 410)

    def test_wrong_nonce_never_grants_account_token(self):
        login, params = self.begin()
        with patch.object(telegram_auth, "_exchange_code", return_value=self.signed_token("x" * 32)):
            self.assertEqual(self.client.get(telegram_auth.CALLBACK,
                params={"state": params["state"][0], "code": "test"}).status_code, 401)
        self.assertEqual(self.client.post(telegram_auth.EXCHANGE,
            json={"poll_token": login["poll_token"]}).status_code, 202)


if __name__ == "__main__":
    unittest.main()

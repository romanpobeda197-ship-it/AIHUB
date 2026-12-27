import gzip
import importlib.util
import io
import json
import os
import sqlite3
import sys
import tempfile
import time
import unittest
from contextlib import closing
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


class _JwkResponse(io.BytesIO):
    def __init__(self, body, encoding=None):
        super().__init__(body)
        self.headers = {"Content-Encoding": encoding} if encoding else {}

    def geturl(self):
        return telegram_auth.TELEGRAM_JWKS


class TelegramJwkClientTest(unittest.TestCase):
    def test_selects_public_key_from_plain_and_gzip_responses(self):
        private = rsa.generate_private_key(public_exponent=65537, key_size=2048)
        public = json.loads(jwt.algorithms.RSAAlgorithm.to_jwk(private.public_key()))
        public.update({"kid": "test-key", "use": "sig", "alg": "RS256"})
        body = json.dumps({"keys": [public]}).encode("utf-8")
        now = int(time.time())
        token = jwt.encode(
            {"iss": "https://oauth.telegram.org", "aud": "9245123430",
             "sub": "test-user", "nonce": "x" * 32, "iat": now, "exp": now + 60},
            private, algorithm="RS256", headers={"kid": "test-key"},
        )

        for encoding, data in ((None, body), ("gzip", gzip.compress(body))):
            with self.subTest(encoding=encoding):
                client = telegram_auth._TelegramJwkClient(telegram_auth.TELEGRAM_JWKS)
                with patch.object(telegram_auth.urllib.request, "urlopen",
                                  return_value=_JwkResponse(data, encoding)) as fetch:
                    for _ in range(2):
                        identity = telegram_auth.verify_telegram_profile(
                            token, client_id="9245123430", expected_nonce="x" * 32, jwks_client=client,
                        )
                        self.assertEqual(identity.subject, "test-user")
                fetch.assert_called_once()

    def test_rejects_corrupt_and_oversized_compressed_responses(self):
        for body in (b"not gzip", gzip.compress(b" " * (telegram_auth.MAX_JWKS_BYTES + 1))):
            client = telegram_auth._TelegramJwkClient(telegram_auth.TELEGRAM_JWKS)
            with patch.object(telegram_auth.urllib.request, "urlopen", return_value=_JwkResponse(body, "gzip")):
                with self.assertRaises(jwt.exceptions.PyJWKClientError):
                    client.fetch_data()
            self.assertIsNone(client.jwk_set_cache.get())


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
        keys = patch.object(telegram_auth, "_TelegramJwkClient", return_value=_Keys(self.private.public_key()))
        keys.start()
        self.addCleanup(keys.stop)
        routes = _Routes()
        telegram_auth.install_routes(routes, connect)
        self.client = TestClient(Starlette(routes=routes.routes))
        self.addCleanup(self.client.close)

    def begin(self, *, android=False):
        headers = {"X-KaitHUB-Return": "android"} if android else {}
        response = self.client.post(telegram_auth.START, headers=headers)
        self.assertEqual(response.status_code, 200)
        params = parse_qs(urlsplit(response.json()["authorization_url"]).query)
        self.assertEqual(params["redirect_uri"], ["https://aihub.nrtstudio.pro:9443" + telegram_auth.CALLBACK])
        self.assertEqual(params["scope"], ["openid profile"])
        return response.json(), params

    def signed_token(self, nonce, **profile):
        now = int(time.time())
        claims = {
            "iss": "https://oauth.telegram.org", "aud": "9245123430",
            "sub": "1234123412341234123", "id": 987654321,
            "nonce": nonce, "iat": now, "exp": now + 120,
        }
        claims.update(profile)
        return jwt.encode(claims, self.private, algorithm="RS256")

    def core(self):
        source = Path(__file__).parent / "app" / "server_v020.py"
        spec = importlib.util.spec_from_file_location("core_under_test", source)
        server = importlib.util.module_from_spec(spec)
        with patch.dict(os.environ, {"AIHUB_DB": self.path}):
            spec.loader.exec_module(server)
        return server

    def test_confirm_then_redeem_once(self):
        login, params = self.begin()
        poll = {"poll_token": login["poll_token"]}
        self.assertEqual(self.client.post(telegram_auth.EXCHANGE, json=poll).status_code, 202)
        with patch.object(telegram_auth, "_exchange_code", return_value=self.signed_token(params["nonce"][0])):
            callback = self.client.get(telegram_auth.CALLBACK, params={"state": params["state"][0], "code": "test"})
        self.assertEqual(callback.status_code, 200)
        self.assertNotIn("token", callback.text.lower())
        self.assertNotIn(telegram_auth.ANDROID_RETURN_URI, callback.text)
        issued = self.client.post(telegram_auth.EXCHANGE, json=poll)
        self.assertEqual(issued.status_code, 200)
        with self.connect() as db:
            self.assertEqual(auth.authenticate(db, issued.json()["token"])["user_id"], issued.json()["user_id"])
            self.assertEqual(db.execute("SELECT provider_id FROM user_identities").fetchone()[0], "1234123412341234123")
        self.assertEqual(self.client.post(telegram_auth.EXCHANGE, json=poll).status_code, 410)
        self.assertEqual(self.client.get(telegram_auth.CALLBACK, params={"state": params["state"][0], "code": "test"}).status_code, 410)

    def test_android_redirect_contains_no_credentials(self):
        login, params = self.begin(android=True)
        state = params["state"][0]
        id_token = self.signed_token(params["nonce"][0])
        with patch.object(telegram_auth, "_exchange_code", return_value=id_token):
            callback = self.client.get(
                telegram_auth.CALLBACK,
                params={"state": state, "code": "test-code"},
                follow_redirects=False,
            )
        self.assertEqual(callback.status_code, 302)
        self.assertEqual(callback.headers["location"], telegram_auth.ANDROID_RETURN_URI)
        self.assertEqual(callback.headers["cache-control"], "no-store")
        self.assertEqual(callback.headers["referrer-policy"], "no-referrer")
        for value in (state, "test-code", id_token, login["poll_token"]):
            self.assertNotIn(value, callback.headers["location"] + callback.text)
        issued = self.client.post(telegram_auth.EXCHANGE, json={"poll_token": login["poll_token"]})
        self.assertEqual(issued.status_code, 200)
        self.assertNotIn(issued.json()["token"], callback.headers["location"] + callback.text)

    def test_startup_upgrades_existing_login_attempts(self):
        with closing(self.connect()) as db, db:
            for column in ("return_to_android", "telegram_display_name", "telegram_avatar_url"):
                db.execute(f"ALTER TABLE telegram_login_attempts DROP COLUMN {column}")
            db.execute("""INSERT INTO telegram_login_attempts
                (state, poll_hash, verifier, nonce, expires_at) VALUES ('old', 'old', 'old', 'old', ?)""",
                (int(time.time()) + 300,))
        telegram_auth.install_routes(_Routes(), self.connect)
        telegram_auth.install_routes(_Routes(), self.connect)
        with closing(self.connect()) as db:
            self.assertEqual(db.execute(
                "SELECT return_to_android, telegram_display_name, telegram_avatar_url "
                "FROM telegram_login_attempts WHERE state = 'old'"
            ).fetchone(), (0, None, None))

    def test_verified_telegram_login_can_open_profile_on_new_core_database(self):
        server = self.core()
        with TestClient(server.app, base_url="http://127.0.0.1:8090") as client:
            start = client.post(telegram_auth.START)
            self.assertEqual(start.status_code, 200)
            login = start.json()
            params = parse_qs(urlsplit(login["authorization_url"]).query)
            with patch.object(telegram_auth, "_exchange_code", return_value=self.signed_token(params["nonce"][0])):
                callback = client.get(telegram_auth.CALLBACK, params={"state": params["state"][0], "code": "test"})
            self.assertEqual(callback.status_code, 200)
            issued = client.post(telegram_auth.EXCHANGE, json={"poll_token": login["poll_token"]})
            self.assertEqual(issued.status_code, 200)
            token = issued.json()["token"]
            profile = client.get("/api/v1/me", headers={"Authorization": f"Bearer {token}"})
            self.assertEqual(profile.status_code, 200)
            body = profile.json()
            self.assertEqual(body["account"]["user_id"], issued.json()["user_id"])
            self.assertEqual(body["account"]["scope"], "account")
            self.assertEqual(body["usage"], {"used": 0, "limit": 0, "remaining": 0, "reset_at": 0})

    def test_telegram_profile_is_only_returned_to_its_account(self):
        server = self.core()
        avatar = "https://cdn4.telesco.pe/file/test-photo.jpg"
        with TestClient(server.app, base_url="http://127.0.0.1:8090") as client:
            def sign_in(sub, **profile):
                login = client.post(telegram_auth.START).json()
                params = parse_qs(urlsplit(login["authorization_url"]).query)
                signed = self.signed_token(params["nonce"][0], sub=sub, **profile)
                with patch.object(telegram_auth, "_exchange_code", return_value=signed):
                    callback = client.get(
                        telegram_auth.CALLBACK, params={"state": params["state"][0], "code": "test"},
                    )
                self.assertEqual(callback.status_code, 200)
                self.assertNotIn(avatar, callback.text)
                issued = client.post(telegram_auth.EXCHANGE, json={"poll_token": login["poll_token"]})
                self.assertEqual(issued.status_code, 200)
                return issued.json()

            account_a = sign_in("sub-a", name="  Test   Name  ", picture=avatar)
            account_b = sign_in("sub-b", preferred_username="test-b", picture="https://other.example/file/photo")
            self.assertNotEqual(account_a["user_id"], account_b["user_id"])
            self.assertEqual(client.get("/api/v1/me").status_code, 401)

            def account(token):
                response = client.get("/api/v1/me", headers={"Authorization": f"Bearer {token}"})
                self.assertEqual(response.status_code, 200)
                return response.json()["account"]

            profile_a = account(account_a["token"])
            self.assertEqual(profile_a["display_name"], "Test Name")
            self.assertEqual(profile_a["avatar_url"], avatar)
            profile_b = account(account_b["token"])
            self.assertEqual(profile_b["display_name"], "test-b")
            self.assertIsNone(profile_b["avatar_url"])

            renewed = sign_in("sub-a", name="Updated")
            self.assertEqual(renewed["user_id"], account_a["user_id"])
            self.assertEqual(account(renewed["token"])["display_name"], "Updated")
            self.assertIsNone(account(renewed["token"])["avatar_url"])

    def test_wrong_nonce_never_grants_account_token(self):
        login, params = self.begin(android=True)
        with patch.object(telegram_auth, "_exchange_code", return_value=self.signed_token("x" * 32)):
            callback = self.client.get(telegram_auth.CALLBACK, params={"state": params["state"][0], "code": "test"})
        self.assertEqual(callback.status_code, 401)
        self.assertNotIn(telegram_auth.ANDROID_RETURN_URI, callback.text)
        self.assertEqual(self.client.post(telegram_auth.EXCHANGE,
            json={"poll_token": login["poll_token"]}).status_code, 202)

    def test_logout_revokes_only_the_current_account_token(self):
        server = self.core()

        with closing(self.connect()) as db, db:
            db.execute("INSERT INTO users VALUES ('u', 'user', 'user', 'active', 'test')")
            token = auth.issue_token(db, "u")
            other_session = auth.issue_token(db, "u")
            mcp_token = auth.issue_token(db, "u", scope="mcp")

        logout = "/api/v1/auth/logout"
        headers = {"Authorization": f"Bearer {token}"}
        with TestClient(server.app, base_url="http://127.0.0.1:8090") as client:
            self.assertEqual(client.post(logout).status_code, 401)
            self.assertEqual(client.post(logout, headers={"Authorization": f"Bearer {mcp_token}"}).status_code, 403)
            revoked = client.post(logout, headers=headers)
            self.assertEqual(revoked.status_code, 204)
            self.assertEqual(revoked.content, b"")
            self.assertEqual(client.get("/api/v1/me", headers=headers).status_code, 401)
            self.assertEqual(client.post(logout, headers=headers).status_code, 401)

        with closing(self.connect()) as db:
            self.assertIsNotNone(auth.authenticate(db, other_session))
            self.assertIsNotNone(auth.authenticate(db, mcp_token))

    def test_scoped_mcp_tokens_keep_accounts_separate_and_rotate(self):
        server = self.core()

        with closing(self.connect()) as db, db:
            server.registry.init_schema(db)
            server.usage.init_schema(db)
            db.execute("""
                CREATE TABLE memory (
                    id INTEGER PRIMARY KEY, user_id TEXT NOT NULL,
                    category TEXT NOT NULL, content TEXT NOT NULL, created_at TEXT NOT NULL
                )
            """)
            for user in ("a", "b"):
                db.execute("INSERT INTO users VALUES (?, ?, 'user', 'active', 'test')", (user, user))
            db.execute("CREATE TABLE user_limits (user_id TEXT PRIMARY KEY, daily_calls INTEGER NOT NULL)")
            db.execute("INSERT INTO user_limits VALUES ('a', 0)")
            account_a = auth.issue_token(db, "a", ttl=60)
            account_b = auth.issue_token(db, "b")
            account_a_other = auth.issue_token(db, "a")
            (expiry_a,) = db.execute("SELECT expires_at FROM auth_tokens WHERE token_hash = ?",
                                     (auth.token_hash(account_a),)).fetchone()

        def bearer(token):
            return {"Authorization": f"Bearer {token}"}

        route = "/api/v1/auth/mcp-token"
        with TestClient(server.app, base_url="http://127.0.0.1:8090") as client:
            def mint(account):
                result = client.post(route, headers=bearer(account))
                self.assertEqual(result.status_code, 200)
                self.assertEqual(result.headers["Cache-Control"], "no-store")
                self.assertEqual(result.json()["scope"], "mcp")
                return result.json()

            def call(token, name, arguments):
                return client.post("/mcp", headers={
                    **bearer(token), "Accept": "application/json, text/event-stream",
                }, json={
                    "jsonrpc": "2.0", "id": 1, "method": "tools/call",
                    "params": {"name": name, "arguments": arguments},
                })

            self.assertEqual(client.post(route).status_code, 401)
            first = mint(account_a)
            self.assertEqual(first["expires_at"], expiry_a)
            token_a = mint(account_a)["access_token"]
            token_b = mint(account_b)["access_token"]
            token_a_other = mint(account_a_other)["access_token"]
            self.assertEqual(call(first["access_token"], "ping", {}).status_code, 401)
            self.assertEqual(client.get("/api/v1/me", headers=bearer(token_a)).status_code, 403)
            self.assertEqual(client.post(route, headers=bearer(token_a)).status_code, 403)

            saved = call(token_a, "memory_save", {"content": "account A private memory"})
            self.assertEqual(saved.status_code, 200)
            self.assertFalse(saved.json()["result"].get("isError", False))
            found = call(token_a, "memory_search", {}).json()["result"]
            other = call(token_b, "memory_search", {}).json()["result"]
            self.assertIn("account A private memory", str(found))
            self.assertFalse(other.get("isError", False))
            self.assertNotIn("account A private memory", str(other))
            profile = client.get("/api/v1/me", headers=bearer(account_a))
            self.assertEqual(profile.json()["usage"]["used"], 2)

            self.assertEqual(client.post("/api/v1/auth/logout", headers=bearer(account_a)).status_code, 204)
            self.assertEqual(call(token_a, "ping", {}).status_code, 401)
            self.assertEqual(call(token_a_other, "ping", {}).status_code, 200)
            self.assertEqual(call(token_b, "ping", {}).status_code, 200)

            # A change in the parent session outside the logout route takes effect immediately.
            with closing(self.connect()) as db, db:
                db.execute("UPDATE auth_tokens SET expires_at = 0 WHERE token_hash = ?",
                           (auth.token_hash(account_b),))
            self.assertEqual(call(token_b, "ping", {}).status_code, 401)


if __name__ == "__main__":
    unittest.main()

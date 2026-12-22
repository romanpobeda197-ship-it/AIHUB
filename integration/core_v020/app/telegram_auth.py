"""Telegram OIDC Authorization Code login for AIHUB Core v0.2.

Android receives a random poll secret, never the Telegram Client Secret. The
browser callback holds no account token and cannot redeem the poll secret.
"""

import asyncio
import base64
import gzip
import hashlib
import io
import json
import os
import re
import secrets
import time
import urllib.error
import urllib.parse
import urllib.request
import zlib
from contextlib import closing

import jwt
from starlette.responses import HTMLResponse, JSONResponse

import registration
from telegram_oidc import TELEGRAM_JWKS, InvalidTelegramIdentity, verify_telegram_profile

START = "/api/v1/auth/telegram/start"
CALLBACK = "/api/v1/auth/telegram/callback"
EXCHANGE = "/api/v1/auth/telegram/exchange"
TTL = 300
MAX_JWKS_BYTES = 128 * 1024
ANDROID_RETURN_URI = "pro.nrtstudio.kaithub.auth://telegram/complete"


class _TelegramJwkClient(jwt.PyJWKClient):
    """Decode the HTTP response before PyJWT selects the signing key."""

    def fetch_data(self):
        request = urllib.request.Request(self.uri, headers=self.headers)
        try:
            with urllib.request.urlopen(
                request, timeout=self.timeout, context=self.ssl_context,
            ) as response:
                if response.geturl() != self.uri:
                    raise ValueError("Unexpected Telegram JWKS URL")
                encoding = response.headers.get("Content-Encoding", "identity").strip().lower()
                body = response.read(MAX_JWKS_BYTES + 1)
            if len(body) > MAX_JWKS_BYTES:
                raise ValueError("Telegram JWKS response too large")
            if encoding == "gzip":
                with gzip.GzipFile(fileobj=io.BytesIO(body)) as decoded:
                    body = decoded.read(MAX_JWKS_BYTES + 1)
                if len(body) > MAX_JWKS_BYTES:
                    raise ValueError("Decoded Telegram JWKS response too large")
            elif encoding != "identity":
                raise ValueError("Unsupported Telegram JWKS encoding")
            data = json.loads(body.decode("utf-8"))
            if not isinstance(data, dict) or not isinstance(data.get("keys"), list) or not data["keys"]:
                raise ValueError("Invalid Telegram JWKS document")
        except urllib.error.HTTPError as error:
            error.close()
            raise jwt.exceptions.PyJWKClientConnectionError("Telegram JWKS request failed") from error
        except (OSError, EOFError, ValueError, zlib.error) as error:
            raise jwt.exceptions.PyJWKClientError("Could not read Telegram JWKS response") from error
        if self.jwk_set_cache is not None:
            self.jwk_set_cache.put(data)
        return data


def _json(data, status=200):
    return JSONResponse(data, status_code=status, headers={"Cache-Control": "no-store"})


def _config():
    client_id = os.environ.get("AIHUB_TELEGRAM_CLIENT_ID", "")
    secret = os.environ.get("AIHUB_TELEGRAM_CLIENT_SECRET", "")
    origin = os.environ.get("AIHUB_PUBLIC_ORIGIN", "")
    parsed = urllib.parse.urlsplit(origin)
    if not (re.fullmatch(r"[1-9][0-9]{0,15}", client_id)
            and secret and len(secret) <= 512
            and parsed.scheme == "https" and parsed.hostname
            and not parsed.username and not parsed.password
            and not parsed.path and not parsed.query and not parsed.fragment
            and origin == f"https://{parsed.netloc}"):
        return None
    return client_id, secret, origin


def _digest(value):
    return hashlib.sha256(value.encode("ascii")).hexdigest()


def _exchange_code(code, verifier, client_id, client_secret, redirect_uri):
    values = urllib.parse.urlencode({
        "grant_type": "authorization_code", "code": code,
        "redirect_uri": redirect_uri, "client_id": client_id,
        "code_verifier": verifier,
    }).encode("ascii")
    basic = base64.b64encode(f"{client_id}:{client_secret}".encode()).decode("ascii")
    request = urllib.request.Request(
        "https://oauth.telegram.org/token", data=values,
        headers={"Content-Type": "application/x-www-form-urlencoded",
                 "Authorization": f"Basic {basic}"}, method="POST",
    )
    with urllib.request.urlopen(request, timeout=5) as response:
        body = response.read(32769)
    if len(body) > 32768:
        raise ValueError("Invalid token response")
    payload = json.loads(body)
    if not isinstance(payload, dict):
        print("TELEGRAM_TOKEN_RESPONSE format=not_object", flush=True)
        raise ValueError("Invalid token response")
    token = payload.get("id_token")
    if not isinstance(token, str):
        # Only fixed labels and booleans; never log response values or tokens.
        error = payload.get("error")
        known = ("invalid_request", "invalid_client", "invalid_grant",
                 "unauthorized_client", "unsupported_grant_type", "invalid_scope",
                 "server_error", "temporarily_unavailable")
        error = error if isinstance(error, str) and error in known else "unclassified"
        nested = payload.get("result")
        nested_id_token = isinstance(nested, dict) and isinstance(nested.get("id_token"), str)
        print(f"TELEGRAM_TOKEN_RESPONSE error={error} access_token={'access_token' in payload} nested_id_token={nested_id_token} id_token_null={token is None}", flush=True)
        raise ValueError("Invalid token response")
    return token


def account_display_fields(db, user_id):
    row = db.execute(
        "SELECT display_name, avatar_url FROM telegram_account_profiles WHERE user_id = ?", (user_id,),
    ).fetchone()
    return {"display_name": row[0], "avatar_url": row[1]} if row else {}


def install_routes(mcp, connect):
    """Install routes before the FastMCP ASGI application is created."""
    with closing(connect()) as db, db:
        db.execute("BEGIN IMMEDIATE")
        db.execute("""
            CREATE TABLE IF NOT EXISTS telegram_login_attempts (
                state TEXT PRIMARY KEY,
                poll_hash TEXT NOT NULL UNIQUE,
                verifier TEXT NOT NULL,
                nonce TEXT NOT NULL,
                expires_at INTEGER NOT NULL,
                claimed INTEGER NOT NULL DEFAULT 0,
                telegram_subject TEXT,
                return_to_android INTEGER NOT NULL DEFAULT 0,
                telegram_display_name TEXT,
                telegram_avatar_url TEXT
            )
        """)
        columns = {row[1] for row in db.execute("PRAGMA table_info(telegram_login_attempts)")}
        for column, definition in (
            ("return_to_android", "INTEGER NOT NULL DEFAULT 0"),
            ("telegram_display_name", "TEXT"),
            ("telegram_avatar_url", "TEXT"),
        ):
            if column not in columns:
                db.execute(f"ALTER TABLE telegram_login_attempts ADD COLUMN {column} {definition}")
        db.execute("""
            CREATE TABLE IF NOT EXISTS telegram_account_profiles (
                user_id TEXT PRIMARY KEY NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                display_name TEXT,
                avatar_url TEXT
            )
        """)
    jwks = _TelegramJwkClient(
        TELEGRAM_JWKS, headers={"Accept-Encoding": "gzip, identity"}, timeout=5,
    )

    @mcp.custom_route(START, methods=["POST"])
    async def start(request):
        config = _config()
        if config is None:
            return _json({"error": "Telegram login unavailable"}, 503)
        client_id, _, origin = config
        return_to_android = request.headers.get("X-KaitHUB-Return") == "android"
        state = secrets.token_urlsafe(32)
        poll_secret = secrets.token_urlsafe(32)
        nonce = secrets.token_urlsafe(32)
        verifier = secrets.token_urlsafe(48)
        challenge = base64.urlsafe_b64encode(
            hashlib.sha256(verifier.encode("ascii")).digest()
        ).rstrip(b"=").decode("ascii")
        now = int(time.time())
        with closing(connect()) as db, db:
            db.execute("BEGIN IMMEDIATE")
            db.execute("DELETE FROM telegram_login_attempts WHERE expires_at < ?", (now,))
            # Keep unauthenticated callers from growing the Core database forever.
            outstanding = db.execute("SELECT COUNT(*) FROM telegram_login_attempts").fetchone()[0]
            if outstanding >= 1000:
                return _json({"error": "Too many login attempts"}, 429)
            db.execute("""INSERT INTO telegram_login_attempts
                (state, poll_hash, verifier, nonce, expires_at, return_to_android)
                VALUES (?, ?, ?, ?, ?, ?)""",
                (state, _digest(poll_secret), verifier, nonce, now + TTL, return_to_android))

        redirect_uri = origin + CALLBACK
        query = urllib.parse.urlencode({
            "client_id": client_id, "redirect_uri": redirect_uri,
            "response_type": "code", "scope": "openid profile",
            "state": state, "nonce": nonce,
            "code_challenge": challenge, "code_challenge_method": "S256",
        })
        return _json({"authorization_url": "https://oauth.telegram.org/auth?" + query,
                      "poll_token": poll_secret, "expires_at": now + TTL})

    @mcp.custom_route(CALLBACK, methods=["GET"])
    async def callback(request):
        config = _config()
        if config is None:
            return _json({"error": "Telegram login unavailable"}, 503)
        client_id, client_secret, origin = config
        state = request.query_params.get("state", "")
        code = request.query_params.get("code", "")
        if (not re.fullmatch(r"[A-Za-z0-9_-]{32,100}", state)
                or not 1 <= len(code) <= 2048):
            return _json({"error": "Invalid login response"}, 400)
        now = int(time.time())
        with closing(connect()) as db, db:
            db.execute("BEGIN IMMEDIATE")
            row = db.execute("""SELECT verifier, nonce, return_to_android FROM telegram_login_attempts
                WHERE state = ? AND expires_at > ? AND claimed = 0""", (state, now)).fetchone()
            if row is None:
                return _json({"error": "Expired login attempt"}, 410)
            db.execute("UPDATE telegram_login_attempts SET claimed = 1 WHERE state = ?", (state,))

        phase = "code_exchange"
        try:
            id_token = await asyncio.to_thread(
                _exchange_code, code, row[0], client_id, client_secret, origin + CALLBACK
            )
            phase = "id_token_verification"
            profile = await asyncio.to_thread(
                verify_telegram_profile, id_token,
                client_id=client_id, expected_nonce=row[1], jwks_client=jwks,
            )
        except (ValueError, InvalidTelegramIdentity, OSError, jwt.PyJWTError) as error:
            # Never log tokens, URLs, response bodies or arbitrary exception text.
            detail = str(error) if isinstance(error, InvalidTelegramIdentity) else type(error).__name__
            cause = type(error.__cause__).__name__ if error.__cause__ else "none"
            status = getattr(error, "code", None)
            status = status if type(status) is int else 0
            print(f"TELEGRAM_AUTH_FAILURE phase={phase} detail={detail} cause={cause} http={status}", flush=True)
            return _json({"error": "Telegram verification failed"}, 401)

        with closing(connect()) as db, db:
            db.execute("BEGIN IMMEDIATE")
            updated = db.execute("""UPDATE telegram_login_attempts
                SET telegram_subject = ?, telegram_display_name = ?, telegram_avatar_url = ?
                WHERE state = ? AND claimed = 1 AND telegram_subject IS NULL
                AND expires_at > ?""",
                (profile.subject, profile.display_name, profile.avatar_url, state, int(time.time()))).rowcount
        if not updated:
            return _json({"error": "Expired login attempt"}, 410)
        page = (
            '<!doctype html><html lang="ru"><meta charset="utf-8">'
            '<meta name="viewport" content="width=device-width, initial-scale=1">'
            "<title>KaitHUB</title><p>Вход подтверждён. Вернитесь в KaitHUB.</p>"
        )
        policy = "default-src 'none'"
        if row[2]:
            # The fixed return link carries no account or OAuth data.
            script_nonce = secrets.token_urlsafe(16)
            page += (
                f'<p><a href="{ANDROID_RETURN_URI}">Открыть KaitHUB</a></p>'
                f'<script nonce="{script_nonce}">'
                f"window.location.replace({json.dumps(ANDROID_RETURN_URI)});</script>"
            )
            policy += f"; script-src 'nonce-{script_nonce}'"
        return HTMLResponse(page, headers={
            "Cache-Control": "no-store",
            "Content-Security-Policy": policy,
            "Referrer-Policy": "no-referrer",
        })

    @mcp.custom_route(EXCHANGE, methods=["POST"])
    async def exchange(request):
        body = bytearray()
        async for chunk in request.stream():
            if len(body) + len(chunk) > 4096:
                return _json({"error": "Invalid request"}, 413)
            body.extend(chunk)
        try:
            data = json.loads(body)
            poll_secret = data["poll_token"]
        except (ValueError, TypeError, KeyError):
            return _json({"error": "Invalid request"}, 400)
        if not isinstance(poll_secret, str) or not re.fullmatch(r"[A-Za-z0-9_-]{32,100}", poll_secret):
            return _json({"error": "Invalid request"}, 400)

        now = int(time.time())
        with closing(connect()) as db, db:
            db.execute("BEGIN IMMEDIATE")
            row = db.execute("""SELECT state, telegram_subject, telegram_display_name, telegram_avatar_url
                FROM telegram_login_attempts
                WHERE poll_hash = ? AND expires_at > ?""", (_digest(poll_secret), now)).fetchone()
            if row is None:
                return _json({"error": "Expired login attempt"}, 410)
            if row[1] is None:
                return _json({"status": "pending"}, 202)
            try:
                result = registration.login_verified_identity(db, "telegram", row[1])
            except PermissionError:
                return _json({"error": "Account unavailable"}, 403)
            db.execute("""INSERT INTO telegram_account_profiles (user_id, display_name, avatar_url)
                VALUES (?, ?, ?) ON CONFLICT(user_id) DO UPDATE SET
                display_name = excluded.display_name, avatar_url = excluded.avatar_url""",
                (result["user_id"], row[2], row[3]))
            db.execute("DELETE FROM telegram_login_attempts WHERE state = ?", (row[0],))
        return _json({"token": result["token"], "user_id": result["user_id"],
                      "expires_at": int(time.time()) + 2592000})

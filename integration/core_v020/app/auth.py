import sqlite3
import secrets
import hashlib
import time
import uuid
from datetime import datetime, timezone

DB = "/data/memory-v020-test.db"
SESSION_MCP_PREFIX = "mcp_"
SESSION_MCP_TTL = 300

def token_hash(token):
    return hashlib.sha256(token.encode("utf-8")).hexdigest()

def issue_token(db, user_id, ttl=2592000, scope="account"):
    if scope not in ("account", "mcp"):
        raise ValueError("Invalid token scope")

    if ttl <= 0:
        raise ValueError("Invalid token lifetime")

    user = db.execute(
        "SELECT status FROM users WHERE id = ?",
        (user_id,)
    ).fetchone()

    if not user or user[0] != "active":
        raise PermissionError("Account unavailable")

    token = secrets.token_hex(32)
    now = int(time.time())
    _insert_token(db, user_id, token, now, now + ttl, scope)
    return token


def _insert_token(db, user_id, token, now, expires_at, scope):
    db.execute("""
        INSERT INTO auth_tokens
        (user_id, token_hash, created_at, expires_at, scope)
        VALUES (?, ?, ?, ?, ?)
    """, (user_id, token_hash(token), now, expires_at, scope))


def init_session_mcp_schema(db):
    db.execute("""
        CREATE TABLE IF NOT EXISTS session_mcp_tokens (
            account_hash TEXT PRIMARY KEY NOT NULL
                REFERENCES auth_tokens(token_hash) ON DELETE CASCADE,
            mcp_hash TEXT UNIQUE NOT NULL
                REFERENCES auth_tokens(token_hash) ON DELETE CASCADE
        )
    """)


def issue_session_mcp_token(db, account_token):
    """Issue one short-lived MCP credential. The caller owns a write transaction."""
    user = authenticate(db, account_token)
    if user is None or user["scope"] != "account":
        raise PermissionError("Account session required")
    now = int(time.time())
    account_hash = token_hash(account_token)
    (account_expiry,) = db.execute(
        "SELECT expires_at FROM auth_tokens WHERE token_hash = ?",
        (account_hash,),
    ).fetchone()
    expires_at = now + SESSION_MCP_TTL
    if account_expiry is not None:
        expires_at = min(expires_at, account_expiry)
    if expires_at <= now:
        raise PermissionError("Account session expired")

    _remove_session_mcp_token(db, account_hash)

    token = SESSION_MCP_PREFIX + secrets.token_hex(32)
    _insert_token(db, user["user_id"], token, now, expires_at, "mcp")
    db.execute("""
        INSERT INTO session_mcp_tokens(account_hash, mcp_hash)
        VALUES (?, ?)
    """, (account_hash, token_hash(token)))
    return {"access_token": token, "expires_at": expires_at, "scope": "mcp"}


def _remove_session_mcp_token(db, account_hash):
    db.execute("""
        DELETE FROM auth_tokens
        WHERE scope = 'mcp'
        AND token_hash = (
            SELECT mcp_hash FROM session_mcp_tokens WHERE account_hash = ?
        )
    """, (account_hash,))
    db.execute("DELETE FROM session_mcp_tokens WHERE account_hash = ?", (account_hash,))

def authenticate(db, token):
    if not isinstance(token, str):
        return None

    if not token or len(token) > 512:
        return None

    hashed = token_hash(token)
    now = int(time.time())
    row = db.execute("""
        SELECT u.id, u.username, u.role, t.scope
        FROM auth_tokens AS t
        JOIN users AS u ON u.id = t.user_id
        WHERE t.token_hash = ?
        AND t.revoked_at IS NULL
        AND (t.expires_at IS NULL OR t.expires_at > ?)
        AND u.status = 'active'
    """, (hashed, now)).fetchone()

    if not row:
        return None

    if token.startswith(SESSION_MCP_PREFIX):
        if row[3] != "mcp" or db.execute("""
            SELECT 1 FROM session_mcp_tokens AS links
            JOIN auth_tokens AS parent ON parent.token_hash = links.account_hash
            WHERE links.mcp_hash = ?
            AND parent.user_id = ?
            AND parent.scope = 'account'
            AND parent.revoked_at IS NULL
            AND (parent.expires_at IS NULL OR parent.expires_at > ?)
        """, (hashed, row[0], now)).fetchone() is None:
            return None

    return {
        "user_id": row[0],
        "username": row[1],
        "role": row[2],
        "scope": row[3]
    }

def revoke_token(db, user_id, token):
    result = db.execute("""
        UPDATE auth_tokens
        SET revoked_at = ?
        WHERE token_hash = ?
        AND user_id = ?
        AND revoked_at IS NULL
    """, (
        int(time.time()),
        token_hash(token),
        user_id
    ))

    return result.rowcount == 1


def revoke_account_session(db, user_id, token):
    if revoke_token(db, user_id, token):
        _remove_session_mcp_token(db, token_hash(token))

def selftest():
    db = sqlite3.connect(
        "file:" + DB + "?mode=rw", uri=True
    )
    db.execute("PRAGMA foreign_keys = ON")
    db.execute("BEGIN IMMEDIATE")

    try:
        uid = str(uuid.uuid4())
        now = datetime.now(timezone.utc).isoformat()

        db.execute("""
            INSERT INTO users
            (id, username, role, status, created_at)
            VALUES (?, ?, 'user', 'active', ?)
        """, (uid, "test_" + uid, now))

        print("TEST USER: OK")

        token = issue_token(db, uid)
        print("TOKEN GENERATION: OK")

        result = authenticate(db, token)
        assert result is not None
        assert result["user_id"] == uid
        print("TOKEN AUTHENTICATION: OK")

        assert result["role"] == "user"
        print("USER ROLE: OK")

        assert authenticate(db, "invalid-token") is None
        print("INVALID TOKEN REJECTED: OK")

        db.execute(
            "UPDATE users SET status='disabled' WHERE id=?",
            (uid,)
        )
        assert authenticate(db, token) is None
        print("DISABLED USER REJECTED: OK")

        db.execute(
            "UPDATE users SET status='active' WHERE id=?",
            (uid,)
        )

        expired = issue_token(db, uid)
        db.execute("""
            UPDATE auth_tokens SET expires_at=?
            WHERE token_hash=?
        """, (int(time.time()) - 1, token_hash(expired)))

        assert authenticate(db, expired) is None
        print("EXPIRED TOKEN REJECTED: OK")

        assert revoke_token(db, uid, token)
        assert authenticate(db, token) is None
        print("REVOKED TOKEN REJECTED: OK")

        print("AUTH SELFTEST SUCCESS")

    finally:
        db.rollback()
        db.close()
        print("TEST DATA ROLLBACK: OK")

if __name__ == "__main__":
    selftest()

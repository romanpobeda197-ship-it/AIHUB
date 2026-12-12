import sqlite3
import secrets
import hashlib
import time
import uuid
from datetime import datetime, timezone

DB = "/data/memory-v020-test.db"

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

    db.execute("""
        INSERT INTO auth_tokens
        (user_id, token_hash, created_at, expires_at, scope)
        VALUES (?, ?, ?, ?, ?)
    """, (user_id, token_hash(token), now, now + ttl, scope))

    return token

def authenticate(db, token):
    if not isinstance(token, str):
        return None

    if not token or len(token) > 512:
        return None

    row = db.execute("""
        SELECT u.id, u.username, u.role, t.scope
        FROM auth_tokens AS t
        JOIN users AS u ON u.id = t.user_id
        WHERE t.token_hash = ?
        AND t.revoked_at IS NULL
        AND (t.expires_at IS NULL OR t.expires_at > ?)
        AND u.status = 'active'
    """, (token_hash(token), int(time.time()))).fetchone()

    if not row:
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

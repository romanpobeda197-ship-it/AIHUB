import sqlite3
import uuid
import time
import re
from datetime import datetime, timezone

from auth import issue_token, authenticate

DB = "/data/memory-v020-test.db"


def normalize_identity(provider, provider_id):
    if not isinstance(provider_id, str):
        raise ValueError("Invalid identity")

    if provider == "phone":
        if not re.fullmatch(
            r"\+[1-9][0-9]{7,14}", provider_id
        ):
            raise ValueError("Invalid phone")

    elif provider == "telegram":
        if not re.fullmatch(
            r"[1-9][0-9]{0,63}", provider_id
        ):
            raise ValueError("Invalid Telegram subject")

    else:
        raise ValueError("Unsupported provider")

    return provider_id


def login_verified_identity(db, provider, provider_id):
    # Internal use only.
    # Identity must already be verified by a trusted provider.
    # Caller must use a write transaction.

    provider_id = normalize_identity(
        provider, provider_id
    )

    row = db.execute("""
        SELECT u.id, u.status
        FROM user_identities AS i
        JOIN users AS u ON u.id = i.user_id
        WHERE i.provider = ?
        AND i.provider_id = ?
    """, (provider, provider_id)).fetchone()

    created = False

    if row:
        uid, status = row

        if status != "active":
            raise PermissionError("Account unavailable")

    else:
        uid = str(uuid.uuid4())
        now = int(time.time())

        db.execute("""
            INSERT INTO users
            (id, username, role, status, created_at)
            VALUES (?, ?, 'user', 'active', ?)
        """, (
            uid,
            "u_" + uid.replace("-", ""),
            datetime.now(timezone.utc).isoformat()
        ))

        db.execute("""
            INSERT INTO user_identities
            (user_id, provider, provider_id,
             verified_at, created_at)
            VALUES (?, ?, ?, ?, ?)
        """, (
            uid, provider, provider_id, now, now
        ))

        created = True

    return {
        "user_id": uid,
        "token": issue_token(db, uid),
        "created": created
    }


def selftest():
    db = sqlite3.connect(
        "file:" + DB + "?mode=rw", uri=True
    )
    db.execute("PRAGMA foreign_keys = ON")
    db.execute("BEGIN IMMEDIATE")

    try:
        owner_before = db.execute("""
            SELECT id, role, status FROM users
            WHERE username = 'owner'
        """).fetchone()

        a = login_verified_identity(
            db, "phone", "+79990000001"
        )
        assert a["created"]
        print("PHONE REGISTRATION LOGIC: OK")

        again = login_verified_identity(
            db, "phone", "+79990000001"
        )

        assert not again["created"]
        assert a["user_id"] == again["user_id"]
        assert a["token"] != again["token"]

        print("REPEAT LOGIN SAME ACCOUNT: OK")

        b = login_verified_identity(
            db, "telegram", "987654321"
        )

        assert b["created"]
        assert a["user_id"] != b["user_id"]

        print("TELEGRAM REGISTRATION LOGIC: OK")
        print("UNIQUE USER IDS: OK")

        for result in (a, again, b):
            user = authenticate(db, result["token"])
            assert user is not None
            assert user["user_id"] == result["user_id"]
            assert user["role"] == "user"

        print("PERSONAL TOKENS: OK")
        print("DEFAULT USER ROLE: OK")

        db.execute("""
            UPDATE users SET status = 'disabled'
            WHERE id = ?
        """, (a["user_id"],))

        assert authenticate(db, a["token"]) is None

        try:
            login_verified_identity(
                db, "phone", "+79990000001"
            )
        except PermissionError:
            print("DISABLED LOGIN BLOCKED: OK")
        else:
            raise RuntimeError("Security failure")

        for provider, value in [
            ("phone", "123"),
            ("telegram", "invalid"),
            ("google", "test")
        ]:
            try:
                login_verified_identity(
                    db, provider, value
                )
            except ValueError:
                pass
            else:
                raise RuntimeError("Invalid identity accepted")

        print("INVALID IDENTITIES BLOCKED: OK")

        owner_after = db.execute("""
            SELECT id, role, status FROM users
            WHERE username = 'owner'
        """).fetchone()

        assert owner_before is not None
        assert owner_before == owner_after

        print("OWNER ACCOUNT UNCHANGED: OK")

        assert not db.execute(
            "PRAGMA foreign_key_check"
        ).fetchall()

        print("FOREIGN KEYS: OK")
        print("REGISTRATION LOGIC SUCCESS")

    finally:
        db.rollback()
        db.close()
        print("TEST DATA ROLLBACK: OK")


if __name__ == "__main__":
    selftest()

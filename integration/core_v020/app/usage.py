import sqlite3
import uuid
import time

from datetime import datetime, timezone
from contextlib import closing

from auth import issue_token
from tool_registry import (
    require_account,
    require_tool
)

DB = "/data/memory-v020-test.db"


def init_schema(db):
    db.execute("""
        CREATE TABLE IF NOT EXISTS usage_logs (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            user_id TEXT NOT NULL REFERENCES users(id),
            tool_name TEXT NOT NULL REFERENCES tools(name),
            status TEXT NOT NULL
                CHECK(status IN ('started','ok','error')),
            created_at INTEGER NOT NULL
        )
    """)

    db.execute("""
        CREATE INDEX IF NOT EXISTS idx_usage_user_time
        ON usage_logs(user_id, created_at)
    """)


def usage_for(db, user_id, now):
    day_start = now - now % 86400

    used = db.execute("""
        SELECT COUNT(*) FROM usage_logs
        WHERE user_id = ?
        AND created_at >= ?
        AND created_at < ?
    """, (
        user_id, day_start, day_start + 86400
    )).fetchone()[0]

    return {
        "used": used,
        # Older APKs require these numeric fields to decode the account profile.
        "limit": 0,
        "remaining": 0,
        "reset_at": 0,
    }


def get_usage(db, token):
    user = require_account(db, token)

    return usage_for(
        db, user["user_id"], int(time.time())
    )


def begin_call(db, token, name):
    # Caller must use BEGIN IMMEDIATE.
    require_tool(db, token, name)
    user = require_account(db, token)

    uid = user["user_id"]
    now = int(time.time())
    cursor = db.execute("""
        INSERT INTO usage_logs
        (user_id, tool_name, status, created_at)
        VALUES (?, ?, 'started', ?)
    """, (uid, name, now))

    return cursor.lastrowid


def finish_call(db, call_id, success):
    if type(success) is not bool:
        raise ValueError("Invalid status")

    result = db.execute("""
        UPDATE usage_logs
        SET status = ?
        WHERE id = ? AND status = 'started'
    """, ("ok" if success else "error", call_id))

    if result.rowcount != 1:
        raise RuntimeError("Invalid call record")


def selftest(db):
    db.execute("SAVEPOINT usage_test")

    try:
        ids = []
        tokens = []

        for role in ("user", "admin"):
            uid = str(uuid.uuid4())

            db.execute("""
                INSERT INTO users
                (id, username, role, status, created_at)
                VALUES (?, ?, ?, 'active', ?)
            """, (
                uid,
                "test_" + uid,
                role,
                datetime.now(timezone.utc).isoformat()
            ))

            ids.append(uid)
            tokens.append(issue_token(db, uid))

        uid_a, _ = ids
        token_a, token_b = tokens

        first = begin_call(db, token_a, "memory_search")
        finish_call(db, first, True)

        second = begin_call(db, token_a, "memory_save")
        finish_call(db, second, False)

        assert get_usage(db, token_a)["used"] == 2
        print("USAGE COUNTER: OK")

        assert get_usage(db, token_b)["used"] == 0
        print("USER STATISTICS ISOLATED: OK")

        statuses = db.execute("""
            SELECT status FROM usage_logs
            WHERE user_id = ?
            ORDER BY id
        """, (uid_a,)).fetchall()

        assert statuses == [("ok",), ("error",)]
        print("SUCCESS AND ERROR LOGGING: OK")

        db.execute("""
            UPDATE usage_logs
            SET created_at = created_at - 86400
            WHERE id = ?
        """, (first,))

        assert get_usage(db, token_a)["used"] == 1
        print("UTC DAILY USAGE: OK")

        try:
            get_usage(db, "invalid-token")
        except PermissionError:
            print("UNAUTHORIZED ACCESS BLOCKED: OK")
        else:
            raise RuntimeError("Security failure")

    finally:
        db.execute("ROLLBACK TO usage_test")
        db.execute("RELEASE usage_test")
        print("TEST DATA ROLLBACK: OK")


if __name__ == "__main__":
    with closing(sqlite3.connect(
        "file:" + DB + "?mode=rw", uri=True
    )) as db, db:

        db.execute("PRAGMA foreign_keys = ON")
        db.execute("BEGIN IMMEDIATE")

        init_schema(db)
        selftest(db)

        assert not db.execute(
            "PRAGMA foreign_key_check"
        ).fetchall()

        assert db.execute(
            "PRAGMA integrity_check"
        ).fetchall() == [("ok",)]

        print("DATABASE INTEGRITY: OK")

    print("USAGE MODULE SUCCESS")

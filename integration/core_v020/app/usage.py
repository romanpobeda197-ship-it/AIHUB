import sqlite3
import uuid
import time

from datetime import datetime, timezone
from contextlib import closing

from auth import issue_token
from tool_registry import (
    require_account,
    require_admin,
    require_tool
)

DB = "/data/memory-v020-test.db"
DEFAULT_DAILY_LIMIT = 200


class LimitExceeded(Exception):
    pass


def init_schema(db):
    db.execute("""
        CREATE TABLE IF NOT EXISTS user_limits (
            user_id TEXT PRIMARY KEY NOT NULL
                REFERENCES users(id),
            daily_calls INTEGER NOT NULL
                CHECK(daily_calls >= 0)
        )
    """)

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


def set_daily_limit(db, token, user_id, limit):
    require_admin(db, token)

    if type(limit) is not int:
        raise ValueError("Invalid limit")

    if not 0 <= limit <= 100000:
        raise ValueError("Invalid limit")

    db.execute("""
        INSERT INTO user_limits
        (user_id, daily_calls)
        VALUES (?, ?)
        ON CONFLICT(user_id)
        DO UPDATE SET daily_calls=excluded.daily_calls
    """, (user_id, limit))


def usage_for(db, user_id, now):
    day_start = now - now % 86400

    row = db.execute("""
        SELECT daily_calls FROM user_limits
        WHERE user_id = ?
    """, (user_id,)).fetchone()

    limit = row[0] if row else DEFAULT_DAILY_LIMIT

    used = db.execute("""
        SELECT COUNT(*) FROM usage_logs
        WHERE user_id = ?
        AND created_at >= ?
        AND created_at < ?
    """, (
        user_id, day_start, day_start + 86400
    )).fetchone()[0]

    return {
        "limit": limit,
        "used": used,
        "remaining": max(0, limit - used),
        "reset_at": day_start + 86400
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
    usage = usage_for(db, uid, now)

    if usage["remaining"] <= 0:
        raise LimitExceeded("Daily limit exceeded")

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

        uid_a, uid_b = ids
        token_a, token_b = tokens

        assert get_usage(db, token_a)["limit"] == 200
        print("DEFAULT DAILY LIMIT: OK")

        set_daily_limit(db, token_b, uid_a, 2)

        assert get_usage(db, token_a)["limit"] == 2
        print("INDIVIDUAL LIMIT: OK")

        try:
            set_daily_limit(db, token_a, uid_a, 9999)
        except PermissionError:
            print("USER LIMIT CHANGE BLOCKED: OK")
        else:
            raise RuntimeError("Security failure")

        first = begin_call(db, token_a, "memory_search")
        finish_call(db, first, True)

        second = begin_call(db, token_a, "memory_save")
        finish_call(db, second, False)

        assert get_usage(db, token_a)["used"] == 2
        assert get_usage(db, token_a)["remaining"] == 0

        print("USAGE COUNTER: OK")

        try:
            begin_call(db, token_a, "memory_search")
        except LimitExceeded:
            print("DAILY LIMIT ENFORCED: OK")
        else:
            raise RuntimeError("Limit bypass")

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

        assert get_usage(db, token_a)["remaining"] == 1
        print("UTC DAILY RESET: OK")

        set_daily_limit(db, token_b, uid_a, 0)

        try:
            begin_call(db, token_a, "ping")
        except LimitExceeded:
            print("ZERO LIMIT BLOCKED: OK")
        else:
            raise RuntimeError("Limit bypass")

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

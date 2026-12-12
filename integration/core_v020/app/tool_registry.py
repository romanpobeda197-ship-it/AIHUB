import sqlite3
import uuid
from datetime import datetime, timezone
from contextlib import closing

from auth import authenticate, issue_token

DB = "/data/memory-v020-test.db"

TOOLS = (
    "ping",
    "memory_save",
    "memory_search",
    "memory_list",
    "memory_get",
    "memory_update",
    "memory_delete",
    "memory_export"
)


def init_schema(db):
    db.execute("""
        CREATE TABLE IF NOT EXISTS tools (
            name TEXT PRIMARY KEY NOT NULL,
            enabled INTEGER NOT NULL DEFAULT 1
                CHECK(enabled IN (0, 1)),
            admin_only INTEGER NOT NULL DEFAULT 0
                CHECK(admin_only IN (0, 1))
        )
    """)

    db.execute("""
        CREATE TABLE IF NOT EXISTS tool_permissions (
            user_id TEXT NOT NULL REFERENCES users(id),
            tool_name TEXT NOT NULL REFERENCES tools(name),
            allowed INTEGER NOT NULL
                CHECK(allowed IN (0, 1)),
            PRIMARY KEY(user_id, tool_name)
        )
    """)

    db.executemany("""
        INSERT OR IGNORE INTO tools(name)
        VALUES (?)
    """, [(name,) for name in TOOLS])


def require_account(db, token):
    user = authenticate(db, token)

    if user is None:
        raise PermissionError("Unauthorized")

    return user


def require_admin(db, token):
    user = require_account(db, token)

    if user["role"] != "admin" or user["scope"] != "account":
        raise PermissionError("Admin required")

    return user


def can_use(db, token, name):
    user = require_account(db, token)

    row = db.execute("""
        SELECT t.enabled, t.admin_only,
               COALESCE(p.allowed, 1)
        FROM tools AS t
        LEFT JOIN tool_permissions AS p
        ON p.tool_name = t.name
        AND p.user_id = ?
        WHERE t.name = ?
    """, (user["user_id"], name)).fetchone()

    if not row:
        return False

    enabled, admin_only, allowed = row

    if not enabled or not allowed:
        return False

    if admin_only and (
        user["role"] != "admin"
        or user["scope"] != "account"
    ):
        return False

    return True


def require_tool(db, token, name):
    if not can_use(db, token, name):
        raise PermissionError("Tool unavailable")


def available_tools(db, token):
    require_account(db, token)

    names = db.execute("""
        SELECT name FROM tools ORDER BY name
    """).fetchall()

    return [
        row[0] for row in names
        if can_use(db, token, row[0])
    ]


def set_tool_enabled(db, token, name, enabled):
    require_admin(db, token)

    if type(enabled) is not bool:
        raise ValueError("Invalid state")

    result = db.execute("""
        UPDATE tools SET enabled = ?
        WHERE name = ?
    """, (int(enabled), name))

    if result.rowcount != 1:
        raise ValueError("Unknown tool")


def set_user_permission(
    db, token, user_id, name, allowed
):
    require_admin(db, token)

    if type(allowed) is not bool:
        raise ValueError("Invalid permission")

    db.execute("""
        INSERT INTO tool_permissions
        (user_id, tool_name, allowed)
        VALUES (?, ?, ?)
        ON CONFLICT(user_id, tool_name)
        DO UPDATE SET allowed = excluded.allowed
    """, (user_id, name, int(allowed)))


def selftest(db):
    db.execute("SAVEPOINT registry_test")

    try:
        tokens = []
        ids = []

        for role in ("user", "admin"):
            uid = str(uuid.uuid4())

            db.execute("""
                INSERT INTO users
                (id, username, role, status, created_at)
                VALUES (?, ?, ?, 'active', ?)
            """, (
                uid, "test_" + uid, role,
                datetime.now(timezone.utc).isoformat()
            ))

            ids.append(uid)
            tokens.append(issue_token(db, uid))

        token_user, token_admin = tokens
        uid_user = ids[0]

        assert len(available_tools(db, token_user)) == 8
        print("TOOL REGISTRY: OK")

        assert not can_use(
            db, token_user, "unknown_tool"
        )
        print("UNKNOWN TOOL BLOCKED: OK")

        try:
            set_tool_enabled(
                db, token_user, "memory_save", False
            )
        except PermissionError:
            print("USER ADMIN ACCESS BLOCKED: OK")
        else:
            raise RuntimeError("Security failure")

        try:
            set_user_permission(
                db, token_user, uid_user,
                "memory_save", False
            )
        except PermissionError:
            print("USER PERMISSION CHANGE BLOCKED: OK")
        else:
            raise RuntimeError("Security failure")

        set_tool_enabled(
            db, token_admin, "memory_save", False
        )

        assert not can_use(
            db, token_user, "memory_save"
        )
        assert not can_use(
            db, token_admin, "memory_save"
        )

        assert "memory_save" not in available_tools(
            db, token_user
        )

        print("GLOBAL TOOL DISABLE: OK")

        set_user_permission(
            db, token_admin, uid_user,
            "memory_save", True
        )

        assert not can_use(
            db, token_user, "memory_save"
        )

        print("GLOBAL BLOCK CANNOT BE BYPASSED: OK")

        set_tool_enabled(
            db, token_admin, "memory_save", True
        )

        assert can_use(
            db, token_user, "memory_save"
        )

        print("GLOBAL TOOL ENABLE: OK")

        set_user_permission(
            db, token_admin, uid_user,
            "memory_export", False
        )

        assert not can_use(
            db, token_user, "memory_export"
        )

        assert can_use(
            db, token_admin, "memory_export"
        )

        print("INDIVIDUAL PERMISSIONS: OK")

        try:
            require_tool(
                db, token_user, "memory_export"
            )
        except PermissionError:
            print("TOOL ACCESS BLOCKED: OK")
        else:
            raise RuntimeError("Security failure")

        db.execute("""
            UPDATE tools SET admin_only = 1
            WHERE name = 'ping'
        """)

        assert not can_use(db, token_user, "ping")
        assert can_use(db, token_admin, "ping")

        print("ADMIN ONLY POLICY: OK")

        try:
            available_tools(db, "invalid")
        except PermissionError:
            print("UNAUTHORIZED ACCESS BLOCKED: OK")
        else:
            raise RuntimeError("Security failure")

    finally:
        db.execute("ROLLBACK TO registry_test")
        db.execute("RELEASE registry_test")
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

        for row in db.execute("""
            SELECT name, enabled FROM tools
            ORDER BY name
        """):
            print("TOOL:", row[0], row[1])

    print("TOOL REGISTRY SUCCESS")

import sqlite3
import uuid
import json
from datetime import datetime, timezone

from auth import issue_token
from memory import require_user, memory_save

DB = "/data/memory-v020-test.db"

FIELDS = ("id", "category", "content", "created_at")


def memory_list(db, token, limit=50, offset=0):
    uid = require_user(db, token)

    if not 1 <= limit <= 100 or offset < 0:
        raise ValueError("Invalid pagination")

    rows = db.execute("""
        SELECT id, category, content, created_at
        FROM memory
        WHERE user_id = ?
        ORDER BY id DESC
        LIMIT ? OFFSET ?
    """, (uid, limit, offset)).fetchall()

    return [dict(zip(FIELDS, row)) for row in rows]


def memory_get(db, token, memory_id):
    uid = require_user(db, token)

    row = db.execute("""
        SELECT id, category, content, created_at
        FROM memory
        WHERE id = ? AND user_id = ?
    """, (memory_id, uid)).fetchone()

    return dict(zip(FIELDS, row)) if row else None


def memory_update(db, token, memory_id,
                  content, category="general"):
    uid = require_user(db, token)

    if not content.strip() or len(content) > 10000:
        raise ValueError("Invalid content")

    cursor = db.execute("""
        UPDATE memory
        SET content = ?, category = ?
        WHERE id = ? AND user_id = ?
    """, (
        content,
        category[:100],
        memory_id,
        uid
    ))

    return cursor.rowcount == 1


def memory_delete(db, token, memory_id):
    uid = require_user(db, token)

    cursor = db.execute("""
        DELETE FROM memory
        WHERE id = ? AND user_id = ?
    """, (memory_id, uid))

    return cursor.rowcount == 1


def memory_export(db, token):
    uid = require_user(db, token)

    rows = db.execute("""
        SELECT id, category, content, created_at
        FROM memory
        WHERE user_id = ?
        ORDER BY id ASC
    """, (uid,)).fetchall()

    return json.dumps({
        "format_version": 1,
        "exported_at": datetime.now(
            timezone.utc
        ).isoformat(),
        "records": [
            dict(zip(FIELDS, row))
            for row in rows
        ]
    }, ensure_ascii=False, indent=2)


def selftest():
    db = sqlite3.connect(
        "file:" + DB + "?mode=rw", uri=True
    )

    db.execute("PRAGMA foreign_keys = ON")
    db.execute("BEGIN IMMEDIATE")

    try:
        uid_a = str(uuid.uuid4())
        uid_b = str(uuid.uuid4())
        now = datetime.now(timezone.utc).isoformat()

        for uid, role in [
            (uid_a, "user"),
            (uid_b, "admin")
        ]:
            db.execute("""
                INSERT INTO users
                (id, username, role, status, created_at)
                VALUES (?, ?, ?, 'active', ?)
            """, (uid, "test_" + uid, role, now))

        token_a = issue_token(db, uid_a)
        token_b = issue_token(db, uid_b)

        id_a = memory_save(
            db, token_a, "SECRET_A", "test"
        )

        id_b = memory_save(
            db, token_b, "SECRET_B", "test"
        )

        assert len(memory_list(db, token_a)) == 1
        assert len(memory_list(db, token_b)) == 1
        print("MEMORY LIST: OK")

        assert memory_get(
            db, token_a, id_a
        )["content"] == "SECRET_A"

        print("MEMORY GET: OK")

        assert memory_get(db, token_a, id_b) is None
        assert memory_get(db, token_b, id_a) is None
        print("CROSS USER READ BLOCKED: OK")

        assert memory_update(
            db, token_a, id_a, "UPDATED_A", "test"
        )

        assert memory_get(
            db, token_a, id_a
        )["content"] == "UPDATED_A"

        print("MEMORY UPDATE: OK")

        assert not memory_update(
            db, token_a, id_b, "HACKED"
        )

        assert not memory_update(
            db, token_b, id_a, "HACKED"
        )

        print("CROSS USER UPDATE BLOCKED: OK")

        assert not memory_delete(db, token_a, id_b)
        assert not memory_delete(db, token_b, id_a)
        print("CROSS USER DELETE BLOCKED: OK")

        export_a = json.loads(
            memory_export(db, token_a)
        )["records"]

        export_b = json.loads(
            memory_export(db, token_b)
        )["records"]

        assert len(export_a) == 1
        assert len(export_b) == 1
        assert export_a[0]["id"] == id_a
        assert export_b[0]["id"] == id_b
        assert export_a[0]["content"] == "UPDATED_A"
        assert export_b[0]["content"] == "SECRET_B"

        print("PRIVATE JSON EXPORT: OK")
        print("ADMIN CROSS ACCESS BLOCKED: OK")

        assert memory_delete(db, token_a, id_a)
        assert memory_get(db, token_a, id_a) is None

        print("MEMORY DELETE: OK")

        assert memory_get(
            db, token_b, id_b
        )["content"] == "SECRET_B"

        print("OTHER USER DATA INTACT: OK")

        operations = [
            lambda: memory_list(db, "invalid"),
            lambda: memory_get(db, "invalid", id_b),
            lambda: memory_update(
                db, "invalid", id_b, "HACKED"
            ),
            lambda: memory_delete(db, "invalid", id_b),
            lambda: memory_export(db, "invalid")
        ]

        for operation in operations:
            try:
                operation()
            except PermissionError:
                pass
            else:
                raise RuntimeError("Security failure")

        print("UNAUTHORIZED ACCESS BLOCKED: OK")
        print("MEMORY MANAGEMENT SUCCESS")

    finally:
        db.rollback()
        db.close()
        print("TEST DATA ROLLBACK: OK")


if __name__ == "__main__":
    selftest()

import sqlite3
import uuid
from datetime import datetime, timezone
from auth import authenticate, issue_token

DB = "/data/memory-v020-test.db"

def require_user(db, token):
    user = authenticate(db, token)
    if user is None:
        raise PermissionError("Unauthorized")
    return user["user_id"]

def memory_save(db, token, content, category="general"):
    uid = require_user(db, token)

    if not content.strip() or len(content) > 10000:
        raise ValueError("Invalid content")

    cursor = db.execute("""
        INSERT INTO memory
        (user_id, category, content, created_at)
        VALUES (?, ?, ?, ?)
    """, (
        uid,
        category[:100],
        content,
        datetime.now(timezone.utc).isoformat()
    ))

    return cursor.lastrowid

def memory_search(db, token, query=""):
    uid = require_user(db, token)

    rows = db.execute("""
        SELECT id, category, content, created_at
        FROM memory
        WHERE user_id = ?
        AND (
            instr(content, ?) > 0
            OR instr(category, ?) > 0
        )
        ORDER BY id DESC
        LIMIT 20
    """, (uid, query, query)).fetchall()

    return [
        dict(zip(
            ("id", "category", "content", "created_at"),
            row
        ))
        for row in rows
    ]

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

        for uid in (uid_a, uid_b):
            db.execute("""
                INSERT INTO users
                (id, username, role, status, created_at)
                VALUES (?, ?, 'user', 'active', ?)
            """, (uid, "test_" + uid, now))

        print("TWO TEST USERS: OK")

        token_a = issue_token(db, uid_a)
        token_b = issue_token(db, uid_b)

        assert token_a != token_b
        print("INDIVIDUAL TOKENS: OK")

        memory_save(db, token_a, "SECRET_A", "test")
        memory_save(db, token_b, "SECRET_B", "test")

        print("PERSONAL MEMORY SAVE: OK")

        a = memory_search(db, token_a)
        b = memory_search(db, token_b)

        assert len(a) == 1
        assert a[0]["content"] == "SECRET_A"

        assert len(b) == 1
        assert b[0]["content"] == "SECRET_B"

        print("PERSONAL MEMORY SEARCH: OK")

        assert memory_search(
            db, token_a, "SECRET_B"
        ) == []

        print("USER A CANNOT READ B: OK")

        assert memory_search(
            db, token_b, "SECRET_A"
        ) == []

        print("USER B CANNOT READ A: OK")

        assert memory_search(
            db, token_a, "AIHUB"
        ) == []

        assert memory_search(
            db, token_b, "AIHUB"
        ) == []

        print("OWNER MEMORY PROTECTED: OK")

        try:
            memory_search(db, "invalid-token")
        except PermissionError:
            print("UNAUTHORIZED ACCESS BLOCKED: OK")
        else:
            raise RuntimeError("Security failure")

        print("MEMORY ISOLATION SUCCESS")

    finally:
        db.rollback()
        db.close()
        print("TEST DATA ROLLBACK: OK")

if __name__ == "__main__":
    selftest()

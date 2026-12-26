import json
import sqlite3
from contextlib import closing, contextmanager
from uuid import UUID

from starlette.responses import JSONResponse, Response

import tool_registry


MAX_BODY_BYTES = 2 * 1024 * 1024
PAGE_SIZE = 100
MAX_REVISION = 2**63 - 1


def init_schema(db):
    db.execute("""
        CREATE TABLE IF NOT EXISTS chat_history (
            user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
            chat_id TEXT NOT NULL,
            revision INTEGER NOT NULL,
            conversation TEXT,
            PRIMARY KEY (user_id, chat_id),
            UNIQUE (user_id, revision)
        )
    """)


def response(data, status=200):
    return JSONResponse(data, status, headers={"Cache-Control": "no-store"})


@contextmanager
def account_transaction(connect, get_token, *, write=False):
    with closing(connect()) as db, db:
        db.execute("BEGIN IMMEDIATE" if write else "BEGIN")
        try:
            account = tool_registry.require_account(db, get_token())
        except PermissionError:
            yield db, None
            return
        yield db, account["user_id"] if account["scope"] == "account" else None


def checked_revision(value):
    if type(value) is not int or not 0 <= value <= MAX_REVISION:
        raise ValueError("Invalid revision")
    return value


def checked_chat_id(value):
    canonical = str(UUID(value))
    if canonical != value:
        raise ValueError("Invalid chat ID")
    return canonical


async def read_json(request):
    raw = bytearray()
    async for chunk in request.stream():
        if len(raw) + len(chunk) > MAX_BODY_BYTES:
            raise OverflowError("Chat too large")
        raw.extend(chunk)
    data = json.loads(raw.decode("utf-8"))
    if not isinstance(data, dict):
        raise ValueError("Expected an object")
    return data


def serialize_conversation(conversation, chat_id):
    if conversation is None:
        return None
    if (
        not isinstance(conversation, dict)
        or conversation.get("id") != chat_id
        or not isinstance(conversation.get("title"), str)
        or not isinstance(conversation.get("messageNodes"), list)
    ):
        raise ValueError("Invalid conversation")
    encoded = json.dumps(conversation, sort_keys=True, ensure_ascii=False, allow_nan=False)
    if len(encoded.encode("utf-8")) > MAX_BODY_BYTES:
        raise OverflowError("Chat too large")
    return encoded


def install_routes(mcp, connect, get_token):
    with closing(connect()) as db, db:
        init_schema(db)

    @mcp.custom_route("/api/v1/chats", methods=["GET"])
    async def list_chats(request):
        try:
            after = checked_revision(int(request.query_params.get("after", "0")))
        except ValueError:
            return response({"error": "Invalid cursor"}, 400)
        with account_transaction(connect, get_token) as (db, user_id):
            if user_id is None:
                return response({"error": "Account session required"}, 401)
            rows = db.execute("""
                SELECT chat_id, revision, conversation IS NULL
                FROM chat_history
                WHERE user_id = ? AND revision > ?
                ORDER BY revision
                LIMIT ?
            """, (user_id, after, PAGE_SIZE + 1)).fetchall()
        entries = [
            {"id": chat_id, "revision": revision, "deleted": bool(deleted)}
            for chat_id, revision, deleted in rows[:PAGE_SIZE]
        ]
        return response({
            "chats": entries,
            "cursor": entries[-1]["revision"] if entries else after,
            "has_more": len(rows) > PAGE_SIZE,
        })

    @mcp.custom_route("/api/v1/chats/{chat_id}", methods=["GET"])
    async def get_chat(request):
        try:
            chat_id = checked_chat_id(request.path_params["chat_id"])
        except ValueError:
            return response({"error": "Invalid chat ID"}, 400)
        with account_transaction(connect, get_token) as (db, user_id):
            if user_id is None:
                return response({"error": "Account session required"}, 401)
            row = db.execute("""
                SELECT revision, conversation FROM chat_history
                WHERE user_id = ? AND chat_id = ?
            """, (user_id, chat_id)).fetchone()
        if row is None:
            return response({"error": "Chat not found"}, 404)
        revision, conversation = row
        return response({
            "id": chat_id,
            "revision": revision,
            "conversation": json.loads(conversation) if conversation is not None else None,
        })

    @mcp.custom_route("/api/v1/chats/{chat_id}", methods=["PUT"])
    async def write_chat(request):
        try:
            chat_id = checked_chat_id(request.path_params["chat_id"])
            data = await read_json(request)
            expected = checked_revision(data.get("expected_revision"))
            if "conversation" not in data:
                raise ValueError("Expected conversation")
            conversation = serialize_conversation(data["conversation"], chat_id)
        except (OverflowError, RecursionError):
            return response({"error": "Chat too large"}, 413)
        except (ValueError, UnicodeError):
            return response({"error": "Invalid chat update"}, 400)
        try:
            with account_transaction(connect, get_token, write=True) as (db, user_id):
                if user_id is None:
                    return response({"error": "Account session required"}, 401)
                previous = db.execute("""
                    SELECT revision, conversation FROM chat_history
                    WHERE user_id = ? AND chat_id = ?
                """, (user_id, chat_id)).fetchone()
                old_revision, old_conversation = previous or (0, None)
                if previous is not None and conversation == old_conversation:
                    return response({"id": chat_id, "revision": old_revision})
                if expected != old_revision or (
                    previous is not None and old_conversation is None
                ):
                    return response({"error": "Revision conflict", "revision": old_revision}, 409)
                if conversation is None and previous is None:
                    return response({"error": "Chat not found"}, 404)
                revision = db.execute("""
                    SELECT COALESCE(MAX(revision), 0) + 1 FROM chat_history WHERE user_id = ?
                """, (user_id,)).fetchone()[0]
                db.execute("""
                    INSERT INTO chat_history (user_id, chat_id, revision, conversation)
                    VALUES (?, ?, ?, ?)
                    ON CONFLICT (user_id, chat_id) DO UPDATE SET
                        revision = excluded.revision,
                        conversation = excluded.conversation
                """, (user_id, chat_id, revision, conversation))
        except sqlite3.OperationalError as error:
            if error.sqlite_errorcode not in (sqlite3.SQLITE_BUSY, sqlite3.SQLITE_LOCKED):
                raise
            return Response(status_code=503, headers={"Cache-Control": "no-store", "Retry-After": "1"})
        return response({"id": chat_id, "revision": revision})

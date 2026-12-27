import os
import sqlite3
import json
from contextvars import ContextVar
from contextlib import closing

from mcp.server.fastmcp import FastMCP
from starlette.responses import JSONResponse

import auth
import memory
import memory_manage as manage
import tool_registry as registry
import usage
import admin_api
import rhythm
import telegram_auth

DB = os.environ.get(
    "AIHUB_DB", "/data/memory-v020-test.db"
)

current_token = ContextVar(
    "current_token", default=None
)

class PolicyMCP(FastMCP):
    async def list_tools(self):
        token = current_token.get()

        with closing(connect()) as db, db:
            db.execute("BEGIN")
            allowed = set(
                registry.available_tools(db, token)
            )

        tools = await super().list_tools()

        return [
            tool for tool in tools
            if tool.name in allowed
        ]


mcp = PolicyMCP(
    "AIHUB Core",
    host="127.0.0.1",
    stateless_http=True,
    json_response=True
)


def connect():
    db = sqlite3.connect(
        "file:" + DB + "?mode=rw", uri=True
    )
    db.execute("PRAGMA foreign_keys = ON")
    return db


class BearerGate:
    def __init__(self, app):
        self.app = app

    async def __call__(self, scope, receive, send):
        if scope["type"] != "http":
            return await self.app(
                scope, receive, send
            )

        # Only these exact login endpoints are public. All other API and MCP
        # requests retain their existing account or MCP bearer checks.
        if (scope.get("path"), scope.get("method")) in {
            ("/api/v1/auth/telegram/start", "POST"),
            ("/api/v1/auth/telegram/callback", "GET"),
            ("/api/v1/auth/telegram/exchange", "POST"),
        }:
            return await self.app(scope, receive, send)

        headers = [
            v.decode("latin-1")
            for k, v in scope["headers"]
            if k.lower() == b"authorization"
        ]

        token = None

        if len(headers) == 1:
            parts = headers[0].split()

            if len(parts) == 2 and \
                    parts[0].lower() == "bearer":
                token = parts[1]

        with closing(connect()) as db:
            user = auth.authenticate(db, token)

        if user is None:
            response = JSONResponse(
                {"error": "Unauthorized"},
                status_code=401,
                headers={
                    "WWW-Authenticate": "Bearer"
                }
            )
            return await response(
                scope, receive, send
            )

        if user["scope"] == "mcp" and scope.get("path") != "/mcp":
            response = JSONResponse(
                {"error": "Token scope forbidden"},
                status_code=403,
                headers={"Cache-Control": "no-store"}
            )
            return await response(scope, receive, send)

        marker = current_token.set(token)

        try:
            await self.app(scope, receive, send)
        finally:
            current_token.reset(marker)


def invoke(function, *args, write=False, tool_name=None):
    token = current_token.get()

    if token is None:
        raise PermissionError("Unauthorized")

    name = tool_name or function.__name__

    with closing(connect()) as db, db:
        db.execute("BEGIN IMMEDIATE")

        call_id = usage.begin_call(db, token, name)

        db.execute("SAVEPOINT tool_operation")

        try:
            result = function(db, token, *args)

        except Exception:
            db.execute("ROLLBACK TO tool_operation")
            db.execute("RELEASE tool_operation")
            usage.finish_call(db, call_id, False)
            db.commit()
            raise

        db.execute("RELEASE tool_operation")
        usage.finish_call(db, call_id, True)

        return result


def ping_payload(db, token):
    return {
        "status": "online",
        "version": "0.2.0-dev"
    }


@mcp.tool()
def ping() -> dict:
    """Check AIHUB Core availability."""
    return invoke(ping_payload, tool_name="ping")


@mcp.tool()
def memory_save(
    content: str, category: str = "general"
) -> dict:
    """Save a personal memory with user consent."""
    mid = invoke(
        memory.memory_save,
        content, category, write=True
    )
    return {"status": "saved", "id": mid}


@mcp.tool()
def memory_search(query: str = "") -> dict:
    """Search personal memories."""
    return {
        "records": invoke(
            memory.memory_search, query
        )
    }


@mcp.tool()
def memory_list(
    limit: int = 50, offset: int = 0
) -> dict:
    """List personal memories."""
    return {
        "records": invoke(
            manage.memory_list, limit, offset
        )
    }


@mcp.tool()
def memory_get(memory_id: int) -> dict:
    """Read a personal memory."""
    return {
        "record": invoke(
            manage.memory_get, memory_id
        )
    }


@mcp.tool()
def memory_update(
    memory_id: int,
    content: str,
    category: str = "general"
) -> dict:
    """Update a personal memory with user consent."""
    return {
        "updated": invoke(
            manage.memory_update,
            memory_id, content, category,
            write=True
        )
    }


@mcp.tool()
def memory_delete(memory_id: int) -> dict:
    """Delete a personal memory with user consent."""
    return {
        "deleted": invoke(
            manage.memory_delete,
            memory_id, write=True
        )
    }


@mcp.tool()
def memory_export() -> dict:
    """Export personal memories."""
    return json.loads(
        invoke(manage.memory_export)
    )


admin_api.install_routes(
    mcp, connect, current_token.get
)
telegram_auth.install_routes(mcp, connect)

app = BearerGate(rhythm.install_worker(mcp.streamable_http_app(), connect))

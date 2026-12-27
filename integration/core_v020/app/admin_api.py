import json
import sqlite3
from contextlib import closing

from starlette.responses import JSONResponse, Response

import auth
import chat_history
import model_catalog
import model_gateway
import tool_registry as registry
import usage
import work_documents


def response(data, status=200):
    return JSONResponse(
        data,
        status_code=status,
        headers={"Cache-Control": "no-store"}
    )


def install_routes(mcp, connect, get_token):
    with closing(connect()) as db, db:
        auth.init_session_mcp_schema(db)
        usage.init_schema(db)
        model_catalog.init_schema(db)
    model_gateway.install_routes(mcp, connect, get_token)
    chat_history.install_routes(mcp, connect, get_token)
    work_documents.install_routes(mcp, connect, get_token)

    @mcp.custom_route("/api/v1/auth/mcp-token", methods=["POST"])
    async def mcp_token(request):
        with closing(connect()) as db, db:
            db.execute("BEGIN IMMEDIATE")
            try:
                token = auth.issue_session_mcp_token(db, get_token())
            except PermissionError:
                return response({"error": "Account session required"}, 401)
        return response(token)

    @mcp.custom_route("/api/v1/auth/logout", methods=["POST"])
    async def logout(request):
        token = get_token()
        with closing(connect()) as db, db:
            db.execute("BEGIN IMMEDIATE")
            try:
                user = registry.require_account(db, token)
            except PermissionError:
                return response({"error": "Unauthorized"}, 401)
            if user["scope"] != "account":
                return response({"error": "Forbidden"}, 403)
            auth.revoke_account_session(db, user["user_id"], token)
        return Response(status_code=204, headers={"Cache-Control": "no-store"})

    @mcp.custom_route("/api/v1/me", methods=["GET"])
    async def account_info(request):
        token = get_token()

        with closing(connect()) as db, db:
            db.execute("BEGIN")

            try:
                user = registry.require_account(db, token)
            except PermissionError:
                return response({"error": "Unauthorized"}, 401)

            if user["scope"] == "account":
                from telegram_auth import account_display_fields
                user.update(account_display_fields(db, user["user_id"]))
            return response({
                "account": user,
                "usage": usage.get_usage(db, token)
            })


    @mcp.custom_route(
        "/api/v1/admin/users", methods=["GET"]
    )
    async def admin_users(request):
        token = get_token()

        with closing(connect()) as db, db:
            db.execute("BEGIN")

            try:
                registry.require_admin(db, token)
            except PermissionError:
                return response({"error": "Forbidden"}, 403)

            try:
                offset = int(
                    request.query_params.get("offset", "0")
                )
                if not 0 <= offset <= 1000000:
                    raise ValueError()
            except ValueError:
                return response({"error": "Invalid offset"}, 400)

            rows = db.execute("""
                SELECT id, username, role, status, created_at
                FROM users
                ORDER BY created_at, id
                LIMIT 100 OFFSET ?
            """, (offset,)).fetchall()

            fields = (
                "id", "username", "role",
                "status", "created_at"
            )

            return response({
                "users": [
                    dict(zip(fields, row)) for row in rows
                ]
            })


    @mcp.custom_route(
        "/api/v1/admin/tools", methods=["GET"]
    )
    async def admin_tools(request):
        token = get_token()

        with closing(connect()) as db, db:
            db.execute("BEGIN")

            try:
                registry.require_admin(db, token)
            except PermissionError:
                return response({"error": "Forbidden"}, 403)

            rows = db.execute("""
                SELECT name, enabled, admin_only
                FROM tools ORDER BY name
            """).fetchall()

            return response({
                "tools": [
                    {
                        "name": row[0],
                        "enabled": bool(row[1]),
                        "admin_only": bool(row[2])
                    }
                    for row in rows
                ]
            })

    @mcp.custom_route("/api/v1/models", methods=["GET"])
    async def account_models(request):
        with closing(connect()) as db:
            try:
                user = registry.require_account(db, get_token())
            except PermissionError:
                return response({"error": "Unauthorized"}, 401)
            if user["scope"] != "account":
                return response({"error": "Forbidden"}, 403)
            return response(dict(model_catalog.list_models(db), work_documents=True, work_canvas=True))

    @mcp.custom_route("/api/v1/admin/models", methods=["GET"])
    async def admin_models(request):
        with closing(connect()) as db:
            try:
                registry.require_admin(db, get_token())
            except PermissionError:
                return response({"error": "Forbidden"}, 403)
            return response(model_catalog.list_models(db, admin=True))


    @mcp.custom_route(
        "/api/v1/admin/control", methods=["POST"]
    )
    async def admin_control(request):
        token = get_token()

        with closing(connect()) as db:
            try:
                registry.require_admin(db, token)
            except PermissionError:
                return response({"error": "Forbidden"}, 403)

        body = bytearray()

        async for chunk in request.stream():
            if len(body) + len(chunk) > 4096:
                return response(
                    {"error": "Request too large"}, 413
                )

            body.extend(chunk)

        try:
            data = json.loads(body)

            if not isinstance(data, dict):
                raise ValueError()

        except (ValueError, TypeError):
            return response({"error": "Invalid JSON"}, 400)

        try:
            with closing(connect()) as db, db:
                db.execute("BEGIN IMMEDIATE")

                registry.require_admin(db, token)

                action = data.get("action")

                if action == "tool_enabled":
                    registry.set_tool_enabled(
                        db, token,
                        data["tool"],
                        data["enabled"]
                    )

                elif action == "user_permission":
                    registry.set_user_permission(
                        db, token,
                        data["user_id"],
                        data["tool"],
                        data["allowed"]
                    )

                elif action == "daily_limit":
                    usage.set_daily_limit(
                        db, token,
                        data["user_id"],
                        data["limit"]
                    )

                elif action == "admin_only":
                    if type(data["enabled"]) is not bool:
                        raise ValueError()

                    cursor = db.execute("""
                        UPDATE tools SET admin_only = ?
                        WHERE name = ?
                    """, (
                        int(data["enabled"]),
                        data["tool"]
                    ))

                    if cursor.rowcount != 1:
                        raise ValueError()

                elif action == "model_upsert":
                    model_catalog.upsert(db, data)

                elif action == "model_enabled":
                    model_catalog.set_enabled(db, data)

                elif action == "model_default":
                    model_catalog.set_default(db, data)

                elif action == "model_routing":
                    model_catalog.set_routing(db, data)

                elif action == "model_limits":
                    model_catalog.set_limits(db, data)

                else:
                    raise ValueError()

            return response({"status": "ok"})

        except model_catalog.RevisionConflict:
            return response({"error": "Catalog changed; reload models"}, 409)

        except PermissionError:
            return response({"error": "Forbidden"}, 403)

        except (
            ValueError, KeyError, TypeError,
            OverflowError, sqlite3.IntegrityError,
            sqlite3.ProgrammingError
        ):
            return response({"error": "Invalid request"}, 400)

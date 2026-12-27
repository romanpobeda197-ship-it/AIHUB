"""Use server-owned TeamoRouter credentials for models enabled in Core."""

import asyncio
import json
import os
import stat
import time
from contextlib import closing
from pathlib import Path

import httpx
from starlette.responses import JSONResponse, Response, StreamingResponse

import model_catalog
import tool_registry

CHAT_PATH = "/api/v1/models/chat/completions"
UPSTREAM_URL = "https://api.teamorouter.com/v1/chat/completions"
KEY_FILE = Path(__file__).resolve().parent / ".kaithub-private" / "teamorouter.key"
MAX_BODY = 128 * 1024
MAX_REPLY = 2 * 1024 * 1024
MAX_OUTPUT_TOKENS = 2048
ECONOMY_OUTPUT_TOKENS = 1024
LONG_CONTEXT_CHARS = 12_000
RESPONSE_TIMEOUT = 90

HEADERS = {"Cache-Control": "no-store"}
CHAT_FIELDS = {
    "model", "messages", "stream", "stream_options", "max_tokens", "max_completion_tokens",
    "temperature", "top_p", "tools", "reasoning_effort", "kaithub_work", "kaithub_fallback",
}


class GatewayError(Exception):
    def __init__(self, status, message, *, details=None):
        super().__init__(message)
        self.status = status
        self.details = details or {}


def provider_key():
    key = os.environ.get("TEAMOROUTER_API_KEY", "").strip()
    if key:
        return key
    try:
        fd = os.open(KEY_FILE, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
        with os.fdopen(fd, "r", encoding="ascii") as secret:
            info = os.fstat(secret.fileno())
            if not stat.S_ISREG(info.st_mode) or info.st_mode & 0o077:
                return ""
            key = secret.read(513).strip()
            return key if 0 < len(key) <= 512 and key.isascii() and all(33 <= ord(c) <= 126 for c in key) else ""
    except (OSError, UnicodeError):
        return ""


def _error(status, message, details=None):
    error = {"message": message}
    error.update(details or {})
    headers = HEADERS.copy()
    if "retry_after" in error:
        headers["Retry-After"] = str(error["retry_after"])
    return JSONResponse({"error": error}, status_code=status, headers=headers)


async def _payload(request):
    body = bytearray()
    async for chunk in request.stream():
        if len(body) + len(chunk) > MAX_BODY:
            raise GatewayError(413, "Request too large")
        body.extend(chunk)
    try:
        data = json.loads(body)
    except (ValueError, RecursionError):
        raise GatewayError(400, "Invalid JSON") from None
    if not isinstance(data, dict) or set(data) - CHAT_FIELDS:
        raise GatewayError(400, "Unsupported chat options")
    model = data.get("model")
    if model not in (None, model_catalog.AUTO_MODEL) and (
            not isinstance(model, str) or not model_catalog.MODEL_ID.fullmatch(model)
    ):
        raise GatewayError(400, "Invalid model ID")
    for field in ("kaithub_work", "kaithub_fallback"):
        if field in data and type(data[field]) is not bool:
            raise GatewayError(400, "Invalid routing option")
    if "reasoning_effort" in data and data["reasoning_effort"] not in model_catalog.REASONING_EFFORTS:
        raise GatewayError(400, "Invalid reasoning effort")
    stream = data.get("stream", False)
    if type(stream) is not bool:
        raise GatewayError(400, "Invalid stream option")
    if "stream_options" in data and (
        not stream or data["stream_options"] != {"include_usage": True}
    ):
        raise GatewayError(400, "Unsupported stream options")
    messages = data.get("messages")
    if not isinstance(messages, list) or not 1 <= len(messages) <= 128:
        raise GatewayError(400, "Expected 1 to 128 messages")
    for message in messages:
        _check_message(message)
    tools = data.get("tools", [])
    if not isinstance(tools, list) or len(tools) > 32:
        raise GatewayError(400, "Expected at most 32 function tools")
    for tool in tools:
        if (not isinstance(tool, dict) or set(tool) != {"type", "function"}
                or tool["type"] != "function" or not isinstance(tool["function"], dict)
                or set(tool["function"]) - {"name", "description", "parameters", "strict"}):
            raise GatewayError(400, "Only function tools are supported")
    for field in ("temperature", "top_p"):
        if field in data:
            value = data[field]
            if type(value) not in (int, float) or not 0 <= value <= (2 if field == "temperature" else 1):
                raise GatewayError(400, "Invalid sampling option")
    if "max_tokens" in data and "max_completion_tokens" in data:
        raise GatewayError(400, "Specify one output limit")
    limit = data.pop("max_completion_tokens", data.pop("max_tokens", MAX_OUTPUT_TOKENS))
    if type(limit) is not int or limit < 1:
        raise GatewayError(400, "Invalid output limit")
    data["max_tokens"] = min(limit, MAX_OUTPUT_TOKENS)
    return data


def _check_message(message):
    if not isinstance(message, dict):
        raise GatewayError(400, "Invalid message")
    role = message.get("role")
    if role not in ("system", "developer", "user", "assistant", "tool"):
        raise GatewayError(400, "Unsupported message role")
    fields = {"role", "content", "name"}
    if role == "assistant":
        fields.add("tool_calls")
        calls = message.get("tool_calls", [])
        if not isinstance(calls, list) or len(calls) > 32 or any(
            not isinstance(call, dict) or set(call) != {"id", "type", "function"}
            or call["type"] != "function" or not isinstance(call["function"], dict)
            or set(call["function"]) != {"name", "arguments"}
            or not all(isinstance(value, str) for value in call["function"].values())
            for call in calls
        ):
            raise GatewayError(400, "Invalid function tool calls")
    if role == "tool":
        fields.add("tool_call_id")
    if set(message) - fields:
        raise GatewayError(400, "Unsupported message fields")
    content = message.get("content")
    if isinstance(content, str) or (content is None and role == "assistant" and message.get("tool_calls")):
        return
    if isinstance(content, list) and all(
        isinstance(part, dict) and set(part) == {"type", "text"}
        and part["type"] == "text" and isinstance(part["text"], str)
        for part in content
    ):
        return
    raise GatewayError(400, "Shared chat supports text messages and function tools")


def _reserve(connect, token, model, *, work, balanced, tools, effort, fallback=False, exclude=None):
    with closing(connect()) as db, db:
        db.execute("BEGIN IMMEDIATE")
        user = tool_registry.require_account(db, token)
        if user["scope"] != "account":
            raise GatewayError(403, "Account session required")
        found = (model_catalog.fallback_chat_model(db, tools=tools, exclude=exclude) if fallback
                 else model_catalog.select_chat_model(db, model, work=work, balanced=balanced, tools=tools, effort=effort))
        if found is None:
            raise GatewayError(404, "Shared chat model unavailable")
        now = int(time.time())
        day = now // 86400
        # Reserve before contacting the provider. A network failure may still be billed.
        db.execute("DELETE FROM model_chat_daily WHERE day < ?", (day,))
        used, total = db.execute("""
            SELECT COALESCE(SUM(CASE WHEN user_id = ? THEN calls ELSE 0 END), 0),
                   COALESCE(SUM(calls), 0)
            FROM model_chat_daily WHERE day = ?
        """, (user["user_id"], day)).fetchone()
        limits = model_catalog.daily_limits(db)
        if used >= limits["account"]:
            raise _daily_limit_error(day, now, "account", used, limits["account"])
        if total >= limits["global"]:
            raise _daily_limit_error(day, now, "global", total, limits["global"])
        db.execute("""
            INSERT INTO model_chat_daily(day, user_id, calls) VALUES (?, ?, 1)
            ON CONFLICT(day, user_id) DO UPDATE SET calls = calls + 1
        """, (day, user["user_id"]))
    return found


def _daily_limit_error(day, now, scope, used, limit):
    reset_at = (day + 1) * 86400
    return GatewayError(429, "Daily shared chat limit reached", details={
        "code": f"{scope}_daily_limit",
        "used": used,
        "limit": limit,
        "reset_at": reset_at,
        "retry_after": reset_at - now,
    })


def _provider_client():
    return httpx.AsyncClient(
        follow_redirects=False, trust_env=False,
        timeout=httpx.Timeout(30, connect=5),
    )


def _validate_reply(upstream, stream):
    if upstream.status_code == 429:
        details = {"code": "provider_rate_limit"}
        retry_after = upstream.headers.get("retry-after", "").strip()
        if 1 <= len(retry_after) <= 6 and retry_after.isascii() and retry_after.isdecimal():
            details["retry_after"] = int(retry_after)
        raise GatewayError(429, "Provider is temporarily limiting requests", details=details)
    if not upstream.is_success:
        raise GatewayError(502, "Provider rejected the chat request")
    media_type = upstream.headers.get("content-type", "").partition(";")[0].strip().lower()
    expected = "text/event-stream" if stream else "application/json"
    if media_type != expected:
        raise GatewayError(502, "Unexpected provider response")


async def _limited_body(upstream):
    size = 0
    async for chunk in upstream.aiter_bytes(chunk_size=None):
        size += len(chunk)
        if size > MAX_REPLY:
            raise GatewayError(502, "Provider response too large")
        yield chunk


class _ChatStream(StreamingResponse):
    def __init__(self, upstream, client, timeout):
        super().__init__(_limited_body(upstream), media_type="text/event-stream", headers=HEADERS)
        self.client = client
        self.upstream = upstream
        self.timeout = timeout

    async def __call__(self, scope, receive, send):
        try:
            await asyncio.wait_for(super().__call__(scope, receive, send), self.timeout)
        finally:
            try:
                await self.upstream.aclose()
            finally:
                await self.client.aclose()


def install_routes(mcp, connect, get_token):
    with closing(connect()) as db, db:
        db.execute("""
            CREATE TABLE IF NOT EXISTS model_chat_daily (
                day INTEGER NOT NULL,
                user_id TEXT NOT NULL,
                calls INTEGER NOT NULL,
                PRIMARY KEY(day, user_id)
            )
        """)

    @mcp.custom_route(CHAT_PATH, methods=["POST"])
    async def chat(request):
        token = get_token()
        try:
            with closing(connect()) as db:
                user = tool_registry.require_account(db, token)
                if user["scope"] != "account":
                    raise GatewayError(403, "Account session required")
            key = provider_key()
            if not key:
                raise GatewayError(503, "Shared chat is not configured")
            payload = await _payload(request)
            model_id = payload.get("model")
            tools = bool(payload.get("tools"))
            effort = payload.pop("reasoning_effort", None)
            fallback_allowed = payload.pop("kaithub_fallback", False)
            work = payload.pop("kaithub_work", False) or effort in ("high", "xhigh", "max")
            balanced = (effort == "medium"
                        or payload["messages"][-1]["role"] == "tool"
                        or len(json.dumps(payload["messages"], ensure_ascii=False)) > LONG_CONTEXT_CHARS)

            model = _reserve(connect, token, model_id, work=work, balanced=balanced, tools=tools, effort=effort)
            deadline = time.monotonic() + RESPONSE_TIMEOUT
            try:
                return await _send(
                    payload, key, model, effort, model_id == model_catalog.AUTO_MODEL, deadline,
                )
            except GatewayError as error:
                # A rejected request can be retried before any reply is delivered.
                if not fallback_allowed or error.status not in (429, 502):
                    raise
                try:
                    fallback = _reserve(connect, token, model_id, work=work, balanced=balanced, tools=tools, effort=effort,
                                        fallback=True, exclude=model["id"])
                except GatewayError as unavailable:
                    if unavailable.status == 404:
                        raise error from None
                    raise
                return await _send(payload, key, fallback, effort, False, deadline)
        except GatewayError as error:
            return _error(error.status, str(error), error.details)
        except PermissionError:
            return _error(401, "Account session required")
        except (httpx.TimeoutException, TimeoutError):
            return _error(504, "Provider timed out")
        except (httpx.HTTPError, ValueError, RecursionError):
            return _error(502, "Provider is unavailable")


async def _send(payload, key, model, effort, auto, deadline):
    body = dict(payload, model=model["id"])
    if effort in model["reasoning_efforts"]:
        body["reasoning_effort"] = effort
    if auto and model["routing_role"] == "economy":
        body["max_tokens"] = min(body["max_tokens"], ECONOMY_OUTPUT_TOKENS)
    client = _provider_client()
    handed_off = False
    upstream = None
    try:
        outbound = client.build_request("POST", UPSTREAM_URL, json=body, headers={
            "Authorization": f"Bearer {key}",
            "Accept": "text/event-stream" if body.get("stream") else "application/json",
        })
        upstream = await asyncio.wait_for(
            client.send(outbound, stream=True), max(0, deadline - time.monotonic()),
        )
        _validate_reply(upstream, body.get("stream"))
        remaining = max(0, deadline - time.monotonic())
        if body.get("stream"):
            handed_off = True
            return _ChatStream(upstream, client, remaining)
        reply = await asyncio.wait_for(_read_body(upstream), remaining)
        return Response(reply, media_type="application/json", headers=HEADERS)
    finally:
        if not handed_off:
            try:
                if upstream is not None:
                    await upstream.aclose()
            finally:
                await client.aclose()


async def _read_body(upstream):
    chunks = [chunk async for chunk in _limited_body(upstream)]
    return b"".join(chunks)

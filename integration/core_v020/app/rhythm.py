"""Account-scoped daily jobs and their private results."""

import asyncio
import json
import logging
import sqlite3
import time
import uuid
from contextlib import asynccontextmanager, closing
from datetime import datetime, timedelta, timezone
from urllib.parse import quote
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

from anyio import CapacityLimiter, to_thread
from starlette.responses import JSONResponse, Response

import rhythm_providers
import tool_registry
import work_documents

BASE = "/api/v1/rhythm"
KINDS = {"text", "news", "vk", "web", "calculate"}
EXPORTS = {"txt", "pdf", "docx"}
HEADERS = {"Cache-Control": "no-store"}
LOGGER = logging.getLogger(__name__)


def init_schema(db):
    db.executescript("""
        CREATE TABLE IF NOT EXISTS rhythm_access (
            user_id TEXT PRIMARY KEY REFERENCES users(id),
            enabled INTEGER NOT NULL CHECK(enabled IN (0,1))
        );
        CREATE TABLE IF NOT EXISTS rhythm_tasks (
            id TEXT PRIMARY KEY,
            user_id TEXT NOT NULL REFERENCES users(id),
            title TEXT NOT NULL,
            kind TEXT NOT NULL,
            prompt TEXT NOT NULL,
            minute INTEGER NOT NULL,
            zone TEXT NOT NULL,
            enabled INTEGER NOT NULL,
            next_at INTEGER NOT NULL,
            schedule TEXT NOT NULL DEFAULT 'daily'
        );
        CREATE INDEX IF NOT EXISTS rhythm_due ON rhythm_tasks(enabled, next_at);
        CREATE TABLE IF NOT EXISTS rhythm_runs (
            id TEXT PRIMARY KEY,
            task_id TEXT NOT NULL REFERENCES rhythm_tasks(id),
            user_id TEXT NOT NULL REFERENCES users(id),
            title TEXT NOT NULL,
            due_at INTEGER NOT NULL,
            started_at INTEGER NOT NULL,
            status TEXT NOT NULL,
            stage TEXT,
            result TEXT NOT NULL DEFAULT '',
            sources TEXT NOT NULL DEFAULT '[]',
            UNIQUE(task_id, due_at)
        );
        CREATE TABLE IF NOT EXISTS rhythm_events (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            user_id TEXT NOT NULL REFERENCES users(id),
            run_id TEXT NOT NULL UNIQUE REFERENCES rhythm_runs(id),
            created_at INTEGER NOT NULL
        );
        CREATE INDEX IF NOT EXISTS rhythm_inbox ON rhythm_events(user_id, id);
        CREATE TABLE IF NOT EXISTS rhythm_images (
            run_id TEXT NOT NULL REFERENCES rhythm_runs(id),
            idx INTEGER NOT NULL,
            content BLOB NOT NULL,
            PRIMARY KEY(run_id, idx)
        );
    """)
    if "schedule" not in {row[1] for row in db.execute("PRAGMA table_info(rhythm_tasks)")}:
        db.execute("ALTER TABLE rhythm_tasks ADD COLUMN schedule TEXT NOT NULL DEFAULT 'daily'")
    if "stage" not in {row[1] for row in db.execute("PRAGMA table_info(rhythm_runs)")}:
        db.execute("ALTER TABLE rhythm_runs ADD COLUMN stage TEXT")


def can_use(db, user_id):
    return db.execute("""
        SELECT 1 FROM users u LEFT JOIN rhythm_access a ON a.user_id=u.id
        WHERE u.id=? AND u.status='active' AND (u.role='admin' OR a.enabled=1)
    """, (user_id,)).fetchone() is not None


def next_run(now, minute, zone):
    local = datetime.fromtimestamp(now, timezone.utc).astimezone(zone)
    # fold=0 gives one run on the fall-back day. A skipped spring-forward time
    # maps forward by the size of the gap.
    candidate = local.replace(hour=minute // 60, minute=minute % 60, second=0, microsecond=0, fold=0)
    if candidate.timestamp() <= now:
        candidate += timedelta(days=1)
    return int(candidate.timestamp())


def uuid_text(value):
    if not isinstance(value, str) or str(uuid.UUID(value)) != value:
        raise ValueError("Invalid id")
    return value


def validate_task(data):
    if not isinstance(data, dict):
        raise ValueError("Invalid task")
    title, prompt, kind = data.get("title"), data.get("prompt"), data.get("kind")
    minute, zone, enabled = data.get("minute"), data.get("zone"), data.get("enabled")
    schedule = data.get("schedule", "daily")
    if schedule not in ("daily", "once", "now"):
        raise ValueError("Invalid frequency")
    if not isinstance(title, str) or not 1 <= len(title.strip()) <= 100:
        raise ValueError("Invalid title")
    if not isinstance(prompt, str) or not 1 <= len(prompt.strip()) <= 2000:
        raise ValueError("Invalid instructions")
    if not isinstance(kind, str) or kind not in KINDS:
        raise ValueError("Invalid task type")
    if type(minute) is not int or not 0 <= minute < 1440 or type(enabled) is not bool:
        raise ValueError("Invalid schedule")
    if not isinstance(zone, str) or not 1 <= len(zone) <= 64:
        raise ValueError("Invalid timezone")
    title.encode("utf-8")
    prompt.encode("utf-8")
    if kind == "calculate":
        try:
            work_documents.calculate(prompt)
        except work_documents.DocumentError as error:
            raise ValueError("Invalid arithmetic expression") from error
    return title.strip(), kind, prompt.strip(), minute, ZoneInfo(zone).key, int(enabled), schedule


def get_tasks(db, user_id):
    return [dict(row, enabled=bool(row["enabled"]), finished=bool(row["finished"]), running=bool(row["running"]))
            for row in db.execute("""
        SELECT t.id,t.title,t.kind,t.prompt,t.minute,t.zone,t.enabled,t.next_at,t.schedule,
               EXISTS (SELECT 1 FROM rhythm_runs r WHERE r.task_id=t.id) AS finished,
               r.id IS NOT NULL AS running, r.stage
        FROM rhythm_tasks t
        LEFT JOIN rhythm_runs r ON r.task_id=t.id AND r.user_id=t.user_id AND r.status='running'
        WHERE t.user_id=? ORDER BY t.enabled DESC,t.next_at,t.id
    """, (user_id,))]


def delegated_task(db, user_id, task_id):
    row = db.execute("""
        SELECT id,title,kind,minute,zone,enabled,next_at,schedule
        FROM rhythm_tasks WHERE user_id=? AND id=?
    """, (user_id, task_id)).fetchone()
    if row is None:
        return None
    return {"status": "accepted", **dict(row), "enabled": bool(row["enabled"])}


def get_events(db, user_id, after=None):
    if after is None:
        rows = db.execute("""
            SELECT e.id AS event_id,e.created_at,r.id,r.task_id,r.title,r.status,r.result,r.sources,
                   (SELECT count(*) FROM rhythm_images i WHERE i.run_id=r.id) AS image_count
            FROM rhythm_events e JOIN rhythm_runs r ON r.id=e.run_id
            WHERE e.user_id=? ORDER BY e.id DESC LIMIT 20
        """, (user_id,))
        return [dict(row, sources=json.loads(row["sources"])) for row in rows]
    return [dict(row) for row in db.execute("""
        SELECT e.id AS event_id,r.title,r.status
        FROM rhythm_events e JOIN rhythm_runs r ON r.id=e.run_id
        WHERE e.user_id=? AND e.id>? ORDER BY e.id LIMIT 100
    """, (user_id, after))]


def claim(db, now):
    db.execute("BEGIN IMMEDIATE")
    # Generation is bounded below this lease. An interrupted charge is not
    # attempted again after a restart.
    stale = db.execute("""
        SELECT id,user_id FROM rhythm_runs WHERE status='running' AND started_at<?
    """, (now - 600,)).fetchall()
    if stale:
        db.executemany("UPDATE rhythm_runs SET status='interrupted' WHERE id=?",
                       [(run,) for run, _ in stale])
        db.executemany("INSERT INTO rhythm_events(user_id,run_id,created_at) VALUES (?,?,?)",
                       [(user, run, now) for run, user in stale if can_use(db, user)])
    task = db.execute("""
        SELECT t.* FROM rhythm_tasks t JOIN users u ON u.id=t.user_id
        LEFT JOIN rhythm_access a ON a.user_id=t.user_id
        WHERE t.enabled=1 AND t.next_at<=? AND u.status='active'
          AND (u.role='admin' OR a.enabled=1)
          AND NOT EXISTS (SELECT 1 FROM rhythm_runs r WHERE r.task_id=t.id AND r.status='running')
        ORDER BY t.next_at,t.id LIMIT 1
    """, (now,)).fetchone()
    if task is None:
        return None
    run = str(uuid.uuid4())
    db.execute("""
        INSERT INTO rhythm_runs(id,task_id,user_id,title,due_at,started_at,status)
        VALUES (?,?,?,?,?,?,'running')
    """, (run, task["id"], task["user_id"], task["title"], task["next_at"], now))
    if task["schedule"] == "daily":
        db.execute("UPDATE rhythm_tasks SET next_at=? WHERE id=?",
                   (next_run(now, task["minute"], ZoneInfo(task["zone"])), task["id"]))
    else:
        db.execute("UPDATE rhythm_tasks SET enabled=0 WHERE id=?", (task["id"],))
    return dict(task, run_id=run)


def report_stage(connect, task, stage):
    try:
        with open_db(connect) as db, db:
            db.execute("""
                UPDATE rhythm_runs SET stage=? WHERE id=? AND user_id=? AND status='running'
            """, (stage, task["run_id"], task["user_id"]))
    except sqlite3.Error:
        LOGGER.warning("Could not save Moxy's current stage")


def complete(db, task, status, result="", sources=(), images=()):
    db.execute("BEGIN IMMEDIATE")
    allowed = can_use(db, task["user_id"])
    if not allowed:
        status, result, sources, images = "access_revoked", "", (), ()
    if db.execute("""
        UPDATE rhythm_runs SET status=?,result=?,sources=? WHERE id=? AND status='running'
    """, (status, result, json.dumps(sources, ensure_ascii=False), task["run_id"])).rowcount != 1:
        return
    if allowed:
        db.executemany("INSERT INTO rhythm_images(run_id,idx,content) VALUES (?,?,?)",
                       [(task["run_id"], i, data) for i, data in enumerate(images)])
        db.execute("INSERT INTO rhythm_events(user_id,run_id,created_at) VALUES (?,?,?)",
                   (task["user_id"], task["run_id"], int(time.time())))


def open_db(connect):
    db = connect()
    db.row_factory = sqlite3.Row
    return closing(db)


async def worker(connect):
    while True:
        task = None
        try:
            with open_db(connect) as db, db:
                task = claim(db, int(time.time()))
            if task is not None:
                status, result, sources, images = await asyncio.wait_for(
                    rhythm_providers.generate(connect, task, lambda stage: report_stage(connect, task, stage)),
                    timeout=420,
                )
                with open_db(connect) as db, db:
                    complete(db, task, status, result, sources, images)
                await asyncio.sleep(0)
                continue
        except asyncio.CancelledError:
            raise
        except Exception as error:
            status = error.code if isinstance(error, rhythm_providers.TaskError) else "failed"
            LOGGER.warning("Rhythm job failed (%s)", status)
            if task:
                try:
                    with open_db(connect) as db, db:
                        complete(db, task, status)
                except sqlite3.Error:
                    LOGGER.warning("Rhythm could not save the job outcome")
        await asyncio.sleep(15)


def install_worker(app, connect):
    existing = app.router.lifespan_context

    @asynccontextmanager
    async def lifespan(asgi):
        async with existing(asgi) as state:
            loop = asyncio.create_task(worker(connect))
            try:
                yield state
            finally:
                loop.cancel()
                await asyncio.gather(loop, return_exceptions=True)

    app.router.lifespan_context = lifespan
    return app


def reply(data, status=200):
    return JSONResponse(data, status_code=status, headers=HEADERS)


async def body(request):
    data = bytearray()
    async for chunk in request.stream():
        data.extend(chunk)
        if len(data) > 16000:
            raise ValueError("Request too large")
    try:
        result = json.loads(data)
    except (UnicodeError, RecursionError) as error:
        raise ValueError("Invalid body") from error
    if not isinstance(result, dict):
        raise ValueError("Invalid body")
    return result


def install_routes(mcp, connect, get_token):
    with open_db(connect) as db, db:
        init_schema(db)
    export_limiter = CapacityLimiter(1)

    def account(db):
        user = tool_registry.require_account(db, get_token())
        if user["scope"] != "account" or not can_use(db, user["user_id"]):
            raise PermissionError("Rhythm subscription required")
        return user["user_id"]

    @mcp.custom_route(BASE, methods=["GET"])
    async def board(request):
        with open_db(connect) as db:
            try:
                uid = account(db)
            except PermissionError:
                return reply({"error": "Rhythm subscription required"}, 403)
            return reply({"tasks": get_tasks(db, uid), "runs": get_events(db, uid),
                          "capabilities": rhythm_providers.capabilities()})

    @mcp.custom_route(BASE + "/access", methods=["GET"])
    async def access(request):
        with open_db(connect) as db:
            try:
                account(db)
            except PermissionError:
                return reply({"error": "Rhythm subscription required"}, 403)
        return reply({"enabled": True})

    async def read_instruction(request):
        data = await body(request)
        instruction, zone = data.get("instruction"), data.get("zone")
        if (not isinstance(instruction, str) or not 1 <= len(instruction.strip()) <= 2000
                or not isinstance(zone, str) or not 1 <= len(zone) <= 64):
            raise ValueError()
        return instruction, ZoneInfo(zone).key

    @mcp.custom_route(BASE + "/plan", methods=["POST"])
    async def plan(request):
        try:
            instruction, timezone_id = await read_instruction(request)
        except (ValueError, ZoneInfoNotFoundError):
            return reply({"error": "Invalid Rhythm request"}, 400)
        with open_db(connect) as db:
            try:
                account(db)
            except PermissionError:
                return reply({"error": "Rhythm subscription required"}, 403)
        try:
            proposal = await rhythm_providers.propose(connect, instruction, timezone_id)
            validate_task(proposal)
        except (ValueError, rhythm_providers.TaskError):
            return reply({"error": "Rhythm could not propose a plan"}, 502)
        return reply(proposal)

    @mcp.custom_route(BASE + "/delegate/{request_id}", methods=["POST"])
    async def delegate(request):
        try:
            instruction, timezone_id = await read_instruction(request)
            request_id = uuid_text(request.path_params["request_id"])
        except (ValueError, ZoneInfoNotFoundError):
            return reply({"error": "Invalid Moxy request"}, 400)
        with open_db(connect) as db:
            try:
                uid = account(db)
            except PermissionError:
                return reply({"error": "Rhythm subscription required"}, 403)
            task_id = str(uuid.uuid5(uuid.NAMESPACE_URL, f"kaithub:moxy:{uid}:{request_id}"))
            existing = delegated_task(db, uid, task_id)
        if existing is not None:
            return reply(existing)

        try:
            proposal = await rhythm_providers.propose(connect, instruction, timezone_id, autonomous=True)
            status = proposal.get("status")
            if status in ("not_requested", "needs_details", "unsupported"):
                return reply({"status": status})
            title, kind, prompt, minute, zone, enabled, schedule = validate_task(proposal)
        except (ValueError, ZoneInfoNotFoundError, rhythm_providers.TaskError):
            return reply({"status": "planning_failed"})

        with open_db(connect) as db, db:
            db.execute("BEGIN IMMEDIATE")
            try:
                if account(db) != uid:
                    raise PermissionError()
            except PermissionError:
                return reply({"error": "Rhythm subscription required"}, 403)
            existing = delegated_task(db, uid, task_id)
            if existing is not None:
                return reply(existing)
            available = rhythm_providers.capabilities()
            missing = "images" if kind == "vk" and proposal.get("requires_images") is True else kind
            if not available.get(kind, False):
                missing = kind
            if not available.get(missing, False):
                return reply({"status": "provider_unavailable", "capability": missing})
            now = int(time.time())
            when = now if schedule == "now" else next_run(now, minute, ZoneInfo(zone))
            db.execute("""
                INSERT INTO rhythm_tasks(id,user_id,title,kind,prompt,minute,zone,enabled,next_at,schedule)
                VALUES (?,?,?,?,?,?,?,?,?,?)
            """, (task_id, uid, title, kind, prompt, minute, zone, enabled, when, schedule))
            return reply(delegated_task(db, uid, task_id))

    @mcp.custom_route(BASE + "/tasks/{task_id}", methods=["PUT"])
    async def save(request):
        try:
            values = validate_task(await body(request))
            task_id = uuid_text(request.path_params["task_id"])
        except (ValueError, ZoneInfoNotFoundError):
            return reply({"error": "Invalid Rhythm task"}, 400)
        with open_db(connect) as db, db:
            db.execute("BEGIN IMMEDIATE")
            try:
                uid = account(db)
            except PermissionError:
                return reply({"error": "Rhythm subscription required"}, 403)
            title, kind, prompt, minute, zone, enabled, schedule = values
            if enabled and not rhythm_providers.capabilities().get(kind, False):
                return reply({"error": "Required provider is not configured"}, 503)
            now = int(time.time())
            when = now if schedule == "now" else next_run(now, minute, ZoneInfo(zone))
            saved = db.execute("""
                INSERT INTO rhythm_tasks(id,user_id,title,kind,prompt,minute,zone,enabled,next_at,schedule)
                VALUES (?,?,?,?,?,?,?,?,?,?)
                ON CONFLICT(id) DO UPDATE SET title=excluded.title,kind=excluded.kind,
                    prompt=excluded.prompt,minute=excluded.minute,zone=excluded.zone,enabled=excluded.enabled,
                    schedule=excluded.schedule,
                    next_at=CASE WHEN rhythm_tasks.minute=excluded.minute AND rhythm_tasks.zone=excluded.zone
                      AND rhythm_tasks.schedule=excluded.schedule AND rhythm_tasks.enabled=excluded.enabled
                      THEN rhythm_tasks.next_at ELSE excluded.next_at END
                WHERE rhythm_tasks.user_id=excluded.user_id
                  AND NOT (rhythm_tasks.schedule!='daily' AND excluded.enabled=1
                    AND EXISTS (SELECT 1 FROM rhythm_runs WHERE task_id=excluded.id))
            """, (task_id, uid, title, kind, prompt, minute, zone, enabled, when, schedule))
            if saved.rowcount != 1 and not db.execute(
                "SELECT 1 FROM rhythm_tasks WHERE id=? AND user_id=?", (task_id, uid),
            ).fetchone():
                return reply({"error": "Task not found"}, 404)
        return reply({"saved": True})

    @mcp.custom_route(BASE + "/events", methods=["GET"])
    async def events(request):
        try:
            raw = request.query_params.get("after", "0")
            if len(raw) > 18 or not raw.isascii() or not raw.isdecimal():
                raise ValueError()
            after = int(raw)
        except ValueError:
            return reply({"error": "Invalid cursor"}, 400)
        with open_db(connect) as db:
            try:
                uid = account(db)
            except PermissionError:
                return reply({"error": "Rhythm subscription required"}, 403)
            return reply({"events": get_events(db, uid, after)})

    @mcp.custom_route(BASE + "/runs/{run_id}/export/{kind}", methods=["GET"])
    async def export_run(request):
        kind = request.path_params["kind"]
        if kind not in EXPORTS:
            return reply({"error": "Unsupported export format"}, 400)
        with open_db(connect) as db:
            try:
                uid = account(db)
            except PermissionError:
                return reply({"error": "Rhythm subscription required"}, 403)
            row = db.execute(
                "SELECT title,result,sources FROM rhythm_runs WHERE user_id = ? AND id = ? AND result != ''",
                (uid, request.path_params["run_id"]),
            ).fetchone()
        if row is None:
            return reply({"error": "Result not found"}, 404)

        lines = ["# " + row["title"], row["result"]]
        sources = json.loads(row["sources"])
        if sources:
            lines += ["## Источники", *[f"- {source['title']} — {source['url']}" for source in sources]]
        text = "".join(char for char in "\n".join(lines) if ord(char) >= 32 or char in "\r\n\t")
        try:
            content = await to_thread.run_sync(
                work_documents.render_document, kind, {"text": text}, limiter=export_limiter,
            )
        except (work_documents.DocumentError, ImportError):
            return reply({"error": "Export is unavailable"}, 503)
        if len(content) > work_documents.MAX_FILE_BYTES:
            return reply({"error": "Generated file is too large"}, 413)
        return Response(content, media_type=work_documents.MIME_TYPES[kind], headers={
            **HEADERS,
            "Content-Disposition": "attachment; filename*=UTF-8''" + quote(f"Результат Moxy.{kind}", safe=""),
            "X-Content-Type-Options": "nosniff",
            "Content-Security-Policy": "sandbox; default-src 'none'",
        })

    @mcp.custom_route(BASE + "/runs/{run_id}/images/{index:int}", methods=["GET"])
    async def image(request):
        with open_db(connect) as db:
            try:
                uid = account(db)
            except PermissionError:
                return reply({"error": "Rhythm subscription required"}, 403)
            row = db.execute("""
                SELECT i.content FROM rhythm_images i JOIN rhythm_runs r ON r.id=i.run_id
                WHERE r.user_id=? AND r.id=? AND i.idx=?
            """, (uid, request.path_params["run_id"], request.path_params["index"])).fetchone()
            if row is None:
                return reply({"error": "Image not found"}, 404)
            return Response(row[0], media_type="image/webp", headers=HEADERS)

    @mcp.custom_route("/api/v1/admin/rhythm/access", methods=["PUT"])
    async def set_access(request):
        try:
            data = await body(request)
            uid = uuid_text(data.get("user_id"))
            enabled = data.get("enabled")
            if type(enabled) is not bool:
                raise ValueError()
        except ValueError:
            return reply({"error": "Invalid access request"}, 400)
        with open_db(connect) as db, db:
            db.execute("BEGIN IMMEDIATE")
            try:
                tool_registry.require_admin(db, get_token())
            except PermissionError:
                return reply({"error": "Forbidden"}, 403)
            if not db.execute("SELECT id FROM users WHERE id=?", (uid,)).fetchone():
                return reply({"error": "Account not found"}, 404)
            db.execute("""
                INSERT INTO rhythm_access(user_id,enabled) VALUES (?,?)
                ON CONFLICT(user_id) DO UPDATE SET enabled=excluded.enabled
            """, (uid, int(enabled)))
        return reply({"enabled": enabled})

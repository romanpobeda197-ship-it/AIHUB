"""Versioned public model choices; provider credentials never enter this catalog."""

import re

MODEL_ID = re.compile(r"[A-Za-z0-9][A-Za-z0-9._/-]{0,95}\Z")
AUTO_MODEL = "kaithub:auto"
REASONING_EFFORTS = ("none", "low", "medium", "high", "xhigh", "max")
DAILY_LIMITS = {"account": 20, "global": 100}
DAILY_LIMIT_CAPS = {"account": 200, "global": 1000}
AUTO_ROLES = ("economy", "balanced", "work")
ROUTING_ROLES = (*AUTO_ROLES, "standard", "fallback")
PROTOCOLS = {"openai_chat", "openai_responses", "anthropic_messages", "gemini"}


class RevisionConflict(Exception):
    pass


def init_schema(db):
    db.execute("""
        CREATE TABLE IF NOT EXISTS model_catalog (
            id TEXT PRIMARY KEY NOT NULL,
            name TEXT NOT NULL,
            provider TEXT NOT NULL CHECK(provider = 'teamorouter'),
            protocol TEXT NOT NULL,
            enabled INTEGER NOT NULL CHECK(enabled IN (0, 1)),
            is_default INTEGER NOT NULL DEFAULT 0 CHECK(is_default IN (0, 1))
        )
    """)
    db.execute("""
        CREATE UNIQUE INDEX IF NOT EXISTS one_default_model
        ON model_catalog(is_default) WHERE is_default = 1
    """)
    db.execute("""
        CREATE TABLE IF NOT EXISTS model_catalog_state (
            singleton INTEGER PRIMARY KEY CHECK(singleton = 1),
            revision INTEGER NOT NULL CHECK(revision >= 0)
        )
    """)
    db.execute("INSERT OR IGNORE INTO model_catalog_state VALUES (1, 0)")
    db.execute("""
        CREATE TABLE IF NOT EXISTS model_chat_limits (
            singleton INTEGER PRIMARY KEY CHECK(singleton = 1),
            account_daily INTEGER NOT NULL,
            global_daily INTEGER NOT NULL
        )
    """)
    columns = {row[1] for row in db.execute("PRAGMA table_info(model_catalog)")}
    for name, definition in (
        ("routing_role", "TEXT NOT NULL DEFAULT 'standard'"),
        ("supports_tools", "INTEGER NOT NULL DEFAULT 1"),
        ("reasoning_efforts", "TEXT NOT NULL DEFAULT ''"),
    ):
        if name not in columns:
            db.execute(f"ALTER TABLE model_catalog ADD COLUMN {name} {definition}")


def _bump(db):
    db.execute("UPDATE model_catalog_state SET revision = revision + 1 WHERE singleton = 1")


def _require_revision(db, data):
    expected = data["expected_revision"]
    if type(expected) is not int or expected < 0:
        raise ValueError("Invalid catalog revision")
    current = db.execute(
        "SELECT revision FROM model_catalog_state WHERE singleton = 1"
    ).fetchone()[0]
    if expected != current:
        raise RevisionConflict()


def upsert(db, data):
    if set(data) != {"action", "id", "name", "protocol", "enabled", "expected_revision"}:
        raise ValueError("Invalid model fields")
    _require_revision(db, data)
    model_id, name, protocol, enabled = (
        data["id"], data["name"], data["protocol"], data["enabled"],
    )
    if not isinstance(model_id, str) or not MODEL_ID.fullmatch(model_id):
        raise ValueError("Invalid model ID")
    if (not isinstance(name, str) or not 1 <= len(name.strip()) <= 80
            or any(ord(char) < 32 or ord(char) == 127 for char in name)):
        raise ValueError("Invalid model name")
    if protocol not in PROTOCOLS or type(enabled) is not bool:
        raise ValueError("Invalid model configuration")
    if db.execute("SELECT 1 FROM model_catalog WHERE id = ?", (model_id,)).fetchone() is None:
        if db.execute("SELECT COUNT(*) FROM model_catalog").fetchone()[0] >= 100:
            raise ValueError("Model limit reached")
    db.execute("""
        INSERT INTO model_catalog(id, name, provider, protocol, enabled)
        VALUES (?, ?, 'teamorouter', ?, ?)
        ON CONFLICT(id) DO UPDATE SET
            name = excluded.name,
            protocol = excluded.protocol,
            enabled = excluded.enabled,
            is_default = CASE WHEN excluded.enabled = 0 THEN 0 ELSE model_catalog.is_default END
    """, (model_id, name.strip(), protocol, int(enabled)))
    _bump(db)


def set_enabled(db, data):
    if set(data) != {"action", "id", "enabled", "expected_revision"} or type(data["enabled"]) is not bool:
        raise ValueError("Invalid model state")
    _require_revision(db, data)
    result = db.execute("""
        UPDATE model_catalog
        SET enabled = ?, is_default = CASE WHEN ? = 0 THEN 0 ELSE is_default END
        WHERE id = ?
    """, (int(data["enabled"]), int(data["enabled"]), data["id"]))
    if result.rowcount != 1:
        raise ValueError("Unknown model")
    _bump(db)


def set_default(db, data):
    if set(data) != {"action", "id", "expected_revision"}:
        raise ValueError("Invalid default model")
    _require_revision(db, data)
    if db.execute(
        "SELECT 1 FROM model_catalog WHERE id = ? AND enabled = 1", (data["id"],)
    ).fetchone() is None:
        raise ValueError("Default must be enabled")
    db.execute("UPDATE model_catalog SET is_default = 0 WHERE is_default = 1")
    db.execute("UPDATE model_catalog SET is_default = 1 WHERE id = ?", (data["id"],))
    _bump(db)


def set_routing(db, data):
    if set(data) != {
        "action", "id", "routing_role", "supports_tools", "reasoning_efforts", "expected_revision",
    }:
        raise ValueError("Invalid routing fields")
    _require_revision(db, data)
    role, tools, efforts = data["routing_role"], data["supports_tools"], data["reasoning_efforts"]
    if (role not in ROUTING_ROLES or type(tools) is not bool
            or not isinstance(efforts, list) or len(efforts) > len(REASONING_EFFORTS)
            or any(effort not in REASONING_EFFORTS for effort in efforts)):
        raise ValueError("Invalid routing configuration")
    current = db.execute("""
        SELECT routing_role FROM model_catalog WHERE id = ? AND protocol = 'openai_chat'
    """, (data["id"],)).fetchone()
    if current is None:
        raise ValueError("Unknown chat model")
    if role != "standard":
        previous_role = current[0] if current[0] in AUTO_ROLES and role in AUTO_ROLES else "standard"
        db.execute("""
            UPDATE model_catalog SET routing_role = ? WHERE routing_role = ? AND id <> ?
        """, (previous_role, role, data["id"]))
    db.execute("""
        UPDATE model_catalog SET routing_role = ?, supports_tools = ?, reasoning_efforts = ? WHERE id = ?
    """, (role, int(tools), ",".join(e for e in REASONING_EFFORTS if e in efforts), data["id"]))
    _bump(db)


def daily_limits(db):
    row = db.execute("SELECT account_daily, global_daily FROM model_chat_limits WHERE singleton = 1").fetchone()
    return dict(zip(DAILY_LIMITS, row)) if row else DAILY_LIMITS.copy()


def set_limits(db, data):
    if set(data) != {"action", "account", "global", "expected_revision"}:
        raise ValueError("Invalid daily limit fields")
    _require_revision(db, data)
    if any(type(data[key]) is not int or not 1 <= data[key] <= cap for key, cap in DAILY_LIMIT_CAPS.items()):
        raise ValueError("Invalid daily limit")
    if data["account"] > data["global"]:
        raise ValueError("Account limit exceeds global limit")
    db.execute("""
        INSERT INTO model_chat_limits VALUES (1, ?, ?)
        ON CONFLICT(singleton) DO UPDATE SET
            account_daily = excluded.account_daily, global_daily = excluded.global_daily
    """, (data["account"], data["global"]))
    _bump(db)


def _models(db, admin=False):
    rows = db.execute("""
        SELECT id, name, provider, protocol, enabled, is_default,
               routing_role, supports_tools, reasoning_efforts
        FROM model_catalog
        WHERE enabled = 1 OR ?
        ORDER BY name, id
    """, (int(admin),))
    return [
        {"id": row[0], "name": row[1], "provider": row[2], "protocol": row[3],
         "enabled": bool(row[4]), "is_default": bool(row[5]), "routing_role": row[6],
         "supports_tools": bool(row[7]), "reasoning_efforts": row[8].split(",") if row[8] else []}
        for row in rows
    ]


def list_models(db, *, admin=False):
    revision = db.execute(
        "SELECT revision FROM model_catalog_state WHERE singleton = 1"
    ).fetchone()[0]
    models = _models(db, admin)
    default = next((model["id"] for model in models if model["is_default"]), None)
    for model in models:
        del model["is_default"]
    catalog = {"revision": revision, "default_id": default, "routing": True, "models": models}
    if admin:
        catalog["daily_limits"] = daily_limits(db)
        catalog["daily_limit_caps"] = DAILY_LIMIT_CAPS
    return catalog


def select_chat_model(db, model_id, *, work, balanced, tools, effort):
    models = [model for model in _models(db) if model["protocol"] == "openai_chat"]
    compatible = [
        model for model in models if not tools or model["supports_tools"]
    ]
    if model_id != AUTO_MODEL:
        return next((model for model in compatible if
                     (model["is_default"] if model_id is None else model["id"] == model_id)), None)

    compatible = [model for model in compatible if model["routing_role"] != "fallback"]
    if work:
        roles = ("work", "balanced", "default", "economy")
    elif balanced:
        roles = ("balanced", "default", "work", "economy")
    elif tools:
        roles = ("economy", "balanced", "work", "default")
    else:
        roles = ("economy", "balanced", "default", "work")
    for candidates in (
        [model for model in compatible if effort in model["reasoning_efforts"]] if effort else compatible,
        compatible,
    ):
        for role in roles:
            found = next((model for model in candidates if
                          (model["is_default"] if role == "default" else model["routing_role"] == role)), None)
            if found:
                return found
        if candidates:
            return candidates[0]
    return None


def fallback_chat_model(db, *, tools, exclude):
    return next((model for model in _models(db) if model["protocol"] == "openai_chat"
                 and model["routing_role"] == "fallback" and model["id"] != exclude
                 and (not tools or model["supports_tools"])), None)

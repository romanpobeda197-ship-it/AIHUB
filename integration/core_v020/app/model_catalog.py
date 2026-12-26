"""Versioned public model choices; provider credentials never enter this catalog."""

import re

MODEL_ID = re.compile(r"[A-Za-z0-9][A-Za-z0-9._/-]{0,95}\Z")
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


def list_models(db, *, admin=False):
    revision = db.execute(
        "SELECT revision FROM model_catalog_state WHERE singleton = 1"
    ).fetchone()[0]
    rows = db.execute("""
        SELECT id, name, provider, protocol, enabled, is_default
        FROM model_catalog
        WHERE enabled = 1 OR ?
        ORDER BY name, id
    """, (int(admin),)).fetchall()
    return {
        "revision": revision,
        "default_id": next((row[0] for row in rows if row[5]), None),
        "models": [
            {"id": row[0], "name": row[1], "provider": row[2],
             "protocol": row[3], "enabled": bool(row[4])}
            for row in rows
        ],
    }

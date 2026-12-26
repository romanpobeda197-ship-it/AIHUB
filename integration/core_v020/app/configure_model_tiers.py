"""Verify and install the initial KaitHUB model assignments using the key already in Core."""

import os
import sqlite3
import sys
from contextlib import closing
from pathlib import Path

import httpx

import model_catalog
import model_gateway

MODELS = (
    ("economy", "gemini-4-hydrogen-free", "Gemini 4 Hydrogen Free", ()),
    ("balanced", "claude-sonnet-5-6", "Claude Sonnet 5.6", ()),
    ("work", "gpt-6.2-astra", "GPT 6.2 Astra", ("low", "medium", "high")),
)

PROBE = {
    "messages": [{"role": "user", "content": "Reply with OK. Do not call tools."}],
    "max_tokens": 512,
    "tools": [{"type": "function", "function": {
        "name": "check", "description": "Deployment test tool",
        "parameters": {"type": "object", "properties": {}, "additionalProperties": False},
    }}],
}


def verify_models():
    key = model_gateway.provider_key()
    if not key:
        raise SystemExit("В Core не настроен ключ TeamoRouter.")
    with httpx.Client(timeout=30, follow_redirects=False, trust_env=False) as client:
        for _, model_id, _, efforts in MODELS:
            for effort in (None, *efforts):
                body = dict(PROBE, model=model_id)
                if effort is not None:
                    body["reasoning_effort"] = effort
                response = client.post(
                    model_gateway.UPSTREAM_URL,
                    headers={"Authorization": f"Bearer {key}"},
                    json=body,
                )
                if response.status_code != 200:
                    level = f" ({effort})" if effort is not None else ""
                    raise SystemExit(f"{model_id}{level}: TeamoRouter вернул HTTP {response.status_code}.")
                try:
                    choice = response.json()["choices"][0]
                    answer = choice["message"]["content"]
                except (ValueError, KeyError, TypeError, IndexError):
                    raise SystemExit(f"{model_id}: TeamoRouter вернул неожиданный ответ.") from None
                if effort is None and (not isinstance(answer, str) or not answer.strip()):
                    raise SystemExit(f"{model_id}: пробный запрос не вернул текст.")
            print(f"TeamoRouter подтвердил {model_id}.")


def configure(db):
    catalog = model_catalog.list_models(db, admin=True)
    by_id = {model["id"]: model for model in catalog["models"]}
    revision = catalog["revision"]

    for role, model_id, name, efforts in MODELS:
        existing = by_id.get(model_id)
        if not existing or existing["protocol"] != "openai_chat" or not existing["enabled"]:
            model_catalog.upsert(db, {
                "action": "model_upsert", "id": model_id,
                "name": existing["name"] if existing else name,
                "protocol": "openai_chat", "enabled": True, "expected_revision": revision,
            })
            revision += 1
        if not existing or (existing["routing_role"], existing["supports_tools"], tuple(existing["reasoning_efforts"])) != (
            role, True, efforts,
        ):
            model_catalog.set_routing(db, {
                "action": "model_routing", "id": model_id, "routing_role": role,
                "supports_tools": True, "reasoning_efforts": list(efforts), "expected_revision": revision,
            })
            revision += 1
            by_id = {model["id"]: model for model in model_catalog.list_models(db, admin=True)["models"]}

    if catalog["default_id"] is None:
        model_catalog.set_default(db, {
            "action": "model_default", "id": MODELS[0][1], "expected_revision": revision,
        })


def main():
    if sys.argv[1:] not in (["--verify"], ["--assign"]):
        raise SystemExit("Используй --verify или --assign.")
    try:
        if sys.argv[1] == "--verify":
            verify_models()
            return
        path = Path(os.environ.get("AIHUB_DB", "/data/memory-v020-test.db"))
        with closing(sqlite3.connect(path.resolve().as_uri() + "?mode=rw", uri=True)) as db, db:
            db.execute("BEGIN IMMEDIATE")
            configure(db)
    except httpx.HTTPError:
        raise SystemExit("Core не смог связаться с TeamoRouter.") from None
    except (OSError, sqlite3.Error, ValueError):
        raise SystemExit("Не удалось обновить каталог моделей Core.") from None
    for role, model_id, _, _ in MODELS:
        print(f"{role}: {model_id}")


if __name__ == "__main__":
    main()

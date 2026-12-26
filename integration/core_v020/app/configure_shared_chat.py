"""Configure the first shared model from a private Docker terminal."""

import getpass
import os
import sqlite3
import sys
import tempfile
from contextlib import closing
from pathlib import Path

import httpx

import model_catalog
import model_gateway

DEFAULT_MODEL = "gemini-4-hydrogen-free"


def verify_provider(key, model):
    # One small request, using the same API and model as the Android chat.
    with httpx.Client(timeout=30, follow_redirects=False, trust_env=False) as client:
        response = client.post(
            model_gateway.UPSTREAM_URL,
            headers={"Authorization": f"Bearer {key}"},
            json={
                "model": model,
                "max_tokens": 64,
                "messages": [{"role": "user", "content": "Reply with OK."}],
            },
        )
    if response.status_code != 200:
        raise SystemExit(f"TeamoRouter отклонил пробный запрос (HTTP {response.status_code}).")
    try:
        answer = response.json()["choices"][0]["message"]["content"]
    except (ValueError, KeyError, TypeError, IndexError):
        answer = None
    if not isinstance(answer, str) or not answer.strip():
        raise SystemExit("TeamoRouter не вернул текст от выбранной модели.")


def save_key(key):
    path = model_gateway.KEY_FILE
    path.parent.mkdir(mode=0o700, exist_ok=True)
    if path.parent.is_symlink() or path.parent.stat().st_mode & 0o077:
        raise SystemExit("Каталог для ключа должен быть закрыт для других пользователей.")
    with tempfile.NamedTemporaryFile(mode="w", encoding="ascii", dir=path.parent, delete=False) as temp:
        temp_path = Path(temp.name)
        try:
            temp.write(key + "\n")
            temp.close()
            temp_path.replace(path)
        finally:
            temp_path.unlink(missing_ok=True)


def prompt_for_key():
    if not sys.stdin.isatty():
        raise SystemExit("Для ввода ключа нужен интерактивный терминал Docker.")
    key = getpass.getpass("Ключ TeamoRouter (ввод скрыт): ").strip()
    if not 0 < len(key) <= 512 or any(ord(char) < 33 or ord(char) > 126 for char in key):
        raise SystemExit("Некорректный формат ключа.")
    return key


def main():
    if len(sys.argv) > 2:
        raise SystemExit("Укажи один ID модели или запусти без аргументов.")
    model = sys.argv[1] if len(sys.argv) == 2 else DEFAULT_MODEL
    if not model_catalog.MODEL_ID.fullmatch(model):
        raise SystemExit("Некорректный ID модели.")
    path = Path(os.environ.get("AIHUB_DB", "/data/memory-v020-test.db"))
    try:
        with closing(sqlite3.connect(path.resolve().as_uri() + "?mode=rw", uri=True)) as db, db:
            if model_catalog.list_models(db)["default_id"] is not None:
                print("У Core уже есть модель по умолчанию.")
                return
            existing_key = model_gateway.provider_key()
            key = existing_key or prompt_for_key()
            verify_provider(key, model)
            db.execute("BEGIN IMMEDIATE")
            current = model_catalog.list_models(db)
            if current["default_id"] is not None:
                raise SystemExit("Модель по умолчанию появилась во время проверки.")
            if not existing_key:
                save_key(key)
            model_catalog.upsert(db, {
                "action": "model_upsert", "id": model,
                "name": "Gemini 4 Hydrogen Free" if model == DEFAULT_MODEL else model,
                "protocol": "openai_chat", "enabled": True,
                "expected_revision": current["revision"],
            })
            model_catalog.set_default(db, {
                "action": "model_default", "id": model,
                "expected_revision": current["revision"] + 1,
            })
    except (httpx.HTTPError, OSError, sqlite3.Error, ValueError):
        raise SystemExit("Не удалось настроить TeamoRouter. Проверь доступ к API и состояние Core.") from None
    print(f"TeamoRouter ответил. Общая модель KaitHUB включена: {model}")


if __name__ == "__main__":
    main()

#!/usr/bin/env bash
# Install chat history on the existing Telegram Core deployment.
set -euo pipefail

core_dir=/opt/aihub/telegram-release
container=kaithub-core-telegram
revision=7ddc72ba6b134c1011ce11ec0e62f4a491831ce9
files=(chat_history.py admin_api.py)
mode=${1:---check}

case "$mode" in
    --check|--apply) [[ $# -le 1 ]] || exit 2 ;;
    *) echo "Используй --check или --apply." >&2; exit 2 ;;
esac
docker inspect --format '{{range .Mounts}}{{println .Source .Destination}}{{end}}' "$container" |
    grep -Fx "$core_dir/app /app" >/dev/null

if [[ "$mode" == --apply ]]; then
    exec 9>"$core_dir/.upgrade-shared-chat.lock"
    flock -n 9
fi
umask 077
scratch=$(mktemp -d)
backup=
rollback=()
replace_file() {
    local source="$1" destination="$2" temp
    temp=$(mktemp "${destination}.new.XXXXXXXX") || return
    if { [[ ! -e "$destination" ]] || chown --reference="$destination" "$temp"; } &&
       if [[ -e "$destination" ]]; then chmod --reference="$destination" "$temp"; else chmod 644 "$temp"; fi &&
       cat "$source" > "$temp" && mv -fT -- "$temp" "$destination"; then
        return 0
    fi
    rm -f -- "$temp"
    return 1
}
finish() {
    local status=$? file
    if (( ${#rollback[@]} )); then
        echo "Ошибка обновления. Восстанавливаю файлы из $backup." >&2
        for file in "${rollback[@]}"; do
            if [[ -f "$backup/$file" ]]; then
                replace_file "$backup/$file" "$core_dir/app/$file" || status=1
            else
                rm -f -- "$core_dir/app/$file" || status=1
            fi
        done
        docker restart "$container" || status=1
    fi
    rm -rf -- "$scratch"
    exit "$status"
}
trap finish EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

for file in "${files[@]}"; do
    curl -fsSL --proto '=https' --proto-redir '=https' --max-time 30 \
        "https://raw.githubusercontent.com/romanpobeda197-ship-it/AIHUB/$revision/integration/core_v020/app/$file" \
        -o "$scratch/$file"
done
python3 - "$core_dir/app" "$scratch" <<'PY'
import sys
from hashlib import sha256
from pathlib import Path

live, staging = map(Path, sys.argv[1:])

def digest(path):
    if path.is_symlink() or not path.is_file():
        raise SystemExit(f"Ожидался обычный файл: {path.name}")
    return sha256(path.read_bytes().rstrip(b"\r\n")).hexdigest()

if digest(live / "server_v020.py") != "b9895bf14742fe7a6b1595ef9ecf5692f52cba576c69fd1d331fe68c3cbce7d8":
    raise SystemExit("Незнакомый server_v020.py. Обновление остановлено.")

versions = {
    "chat_history.py": ("e825bf8b81c7d4ca7e4b9a3be9fdf521550988d9a9fc58b60c925d9c1b1729e1", None),
    "admin_api.py": (
        "e2b087d33b9f9ed1a02e50a3383d925fcfd1cc9522ded18fa0d8fe4763c605f3",
        "d21c9b931da3c7afcd407d20bed8225e9d227b65faf8122827386ecedd2dbc34",
    ),
}
changed = []
for name, allowed in versions.items():
    installed, candidate = live / name, staging / name
    current = digest(installed) if installed.exists() or installed.is_symlink() else None
    if current not in allowed:
        raise SystemExit(f"Незнакомая версия {name}. Обновление остановлено.")
    if digest(candidate) != allowed[0]:
        raise SystemExit(f"Контрольная сумма {name} не совпала. Обновление остановлено.")
    compile(candidate.read_bytes(), name, "exec")
    if current != allowed[0]:
        changed.append(name)
(staging / "changed").write_text("".join(name + "\n" for name in changed))
PY

mapfile -t changed < "$scratch/changed"
if (( ${#changed[@]} == 0 )); then
    echo "Chat History уже установлена."
    exit 0
fi
if [[ "$mode" == --check ]]; then
    printf 'Проверен файл для обновления: %s\n' "${changed[@]}"
    exit 0
fi

backup=$(mktemp -d "$core_dir/backup-chat-history-v04.XXXXXXXX")
for file in "${changed[@]}"; do
    if [[ -f "$core_dir/app/$file" ]]; then
        cp -p -- "$core_dir/app/$file" "$backup/$file"
    fi
done
for file in "${changed[@]}"; do
    rollback+=("$file")
    replace_file "$scratch/$file" "$core_dir/app/$file"
done
docker restart "$container"
docker exec -i "$container" python3 - <<'PY'
import os
import sqlite3
import time
from pathlib import Path

import httpx

db_uri = Path(os.environ.get("AIHUB_DB", "/data/memory-v020-test.db")).resolve().as_uri() + "?mode=ro"
with httpx.Client(timeout=2, trust_env=False) as client:
    for attempt in range(8):
        try:
            with sqlite3.connect(db_uri, uri=True) as db:
                db.execute("SELECT user_id, chat_id, revision, conversation FROM chat_history LIMIT 0")
            if all(
                client.get(f"http://127.0.0.1:8090{path}").status_code == 401
                for path in ("/api/v1/chats", "/api/v1/me")
            ):
                break
        except (sqlite3.Error, httpx.HTTPError):
            pass
        if attempt < 7:
            time.sleep(1)
    else:
        raise SystemExit("Core не прошёл проверку после перезапуска.")
PY
rollback=()
echo "История чатов включена. Резервная копия исходников: $backup"

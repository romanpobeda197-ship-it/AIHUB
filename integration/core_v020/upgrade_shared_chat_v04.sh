#!/usr/bin/env bash
# Install the shared chat routes on the existing Telegram Core deployment.
set -euo pipefail

core_dir=/opt/aihub/telegram-release
container=kaithub-core-telegram
revision=0a8063fd3797f975618078164f9859e3a3c67156
files=(admin_api.py model_catalog.py model_gateway.py configure_shared_chat.py)
mode=${1:---check}

case "$mode" in
    --check|--apply) [[ $# -le 1 ]] || exit 2 ;;
    *) echo "Используй --check или --apply." >&2; exit 2 ;;
esac
docker inspect --format '{{range .Mounts}}{{println .Source .Destination}}{{end}}' "$container" |
    grep -Fx "$core_dir/app /app" >/dev/null
docker exec "$container" python3 -c 'import httpx, starlette.responses'

if [[ "$mode" == --apply ]]; then
    exec 9>"$core_dir/.upgrade-shared-chat.lock"
    flock -n 9
fi
scratch=$(mktemp -d)
backup=""
rollback=0
replace_file() {
    local source="$1" destination="$2" temp
    temp=$(mktemp "${destination}.new.XXXXXXXX") || return
    if { [[ ! -e "$destination" ]] || chown --reference="$destination" "$temp"; } &&
       if [[ -e "$destination" ]]; then chmod --reference="$destination" "$temp"; else chmod 644 "$temp"; fi &&
       cat "$source" > "$temp" && mv -f "$temp" "$destination"; then
        return 0
    fi
    rm -f -- "$temp"
    return 1
}
finish() {
    local status=$?
    if (( rollback )); then
        echo "Ошибка обновления. Восстанавливаю файлы из $backup." >&2
        for file in "${changed[@]}"; do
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
    # Target digest followed by known older versions. None permits a new file.
    "admin_api.py": (
        "d21c9b931da3c7afcd407d20bed8225e9d227b65faf8122827386ecedd2dbc34",
        "f251f01ba14db8e83ffc0172595b3d065dc8018b3bd97274c604d8f47471b5d8",
        "f87679ab32674901877350d25e6d5b8f636144085e0bd2241f3dba706f5b7d11",
        "3269aa6d00cc82561012d35745565f7fbff483368f769376331469ef3b3136f8",
        "929f958b37a3b29cc5eaf249f7ed1648f80d33dcd90a98c0adfb6f4b2c3a7c6e",
        "e895e0f17de25819dbb3ff54346916f1f2f02b3432a31ecaed89d671b3499c37",
    ),
    "model_catalog.py": ("4f8030773a32e5ef5e4ccdf2f8b8ae1c0df1e870d4b1c75bfdaa1c6912943c03", None),
    "model_gateway.py": (
        "c06c2f799806aa54d3ecfa552076c5d24d164499cf3e0c5fa016c359a5d96594",
        "b10d0fc36addda8fb61e8e70be8c433f146c2c289b1e2d7e51bc5d5f428cafbd",
        None,
    ),
    "configure_shared_chat.py": ("ae8243b6fdb9017fe20ed1ddf0cb73fb7e3253e652b595a6c0dd6002780722d4", None),
}
changed = []
for name, allowed in versions.items():
    installed = live / name
    candidate = staging / name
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
    echo "Core уже обновлён."
    exit 0
fi
if [[ "$mode" == --check ]]; then
    printf 'Проверен файл для обновления: %s\n' "${changed[@]}"
    exit 0
fi

backup=$(mktemp -d "$core_dir/backup-shared-chat-v04.XXXXXXXX")
for file in "${changed[@]}"; do
    if [[ -f "$core_dir/app/$file" ]]; then
        cp -p "$core_dir/app/$file" "$backup/$file"
    fi
done
rollback=1
# Install the entry point last, once its imports are available.
for file in model_catalog.py model_gateway.py configure_shared_chat.py admin_api.py; do
    if [[ -f "$scratch/$file" ]] && [[ " ${changed[*]} " == *" $file "* ]]; then
        replace_file "$scratch/$file" "$core_dir/app/$file"
    fi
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
                db.execute("SELECT revision FROM model_catalog_state").fetchone()
                db.execute("SELECT day FROM model_chat_daily LIMIT 0")
            if client.get("http://127.0.0.1:8090/api/v1/me").status_code == 401:
                break
        except (sqlite3.Error, httpx.HTTPError):
            pass
        if attempt < 7:
            time.sleep(1)
    else:
        raise SystemExit("Core не прошёл проверку после перезапуска.")
PY
rollback=0
echo "Core отвечает. Резервная копия исходников: $backup"

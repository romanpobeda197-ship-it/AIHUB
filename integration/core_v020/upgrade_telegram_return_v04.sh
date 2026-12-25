#!/usr/bin/env bash
# Update only Telegram's Android return route. Leave other Core files untouched.
set -euo pipefail

core_dir=/opt/aihub/telegram-release
container=kaithub-core-telegram
revision=c253c293bdb5d9463e20d03d72baf5101c0d581d
files=(telegram_auth.py)

docker inspect --format '{{range .Mounts}}{{println .Source .Destination}}{{end}}' "$container" |
    grep -Fx "$core_dir/app /app" >/dev/null

scratch=$(mktemp -d)
trap 'rm -rf -- "$scratch"' EXIT
for file in "${files[@]}"; do
    curl -fsSL --proto '=https' --proto-redir '=https' --max-time 30 \
        "https://raw.githubusercontent.com/romanpobeda197-ship-it/AIHUB/$revision/integration/core_v020/app/$file" \
        -o "$scratch/$file"
done

python3 - "$core_dir/app" "$scratch" <<'PY'
from hashlib import sha256
from pathlib import Path
import sys

live, staging = map(Path, sys.argv[1:])
def digest(path):
    return sha256(path.read_bytes().rstrip(b"\r\n")).hexdigest()

if digest(live / "server_v020.py") != "b9895bf14742fe7a6b1595ef9ecf5692f52cba576c69fd1d331fe68c3cbce7d8":
    raise SystemExit("Знакомая версия server_v020.py не найдена. Обновление остановлено.")

versions = {
    "telegram_auth.py": (
        "e35d6c3b9d566c9fad22fe9994d2f8e4e9ecacec0ec347cb71f87f97694d4e02",
        "2cb68815e5d7950dc78cc1a79f159c7e5fa51931b1a344581644eac4c4efd0ff",
        "686c9f446d592731248d87c951794329a327d08b4794301e29c3dc6c26dd68a9",
        "6b12bc92bd44ca997cdf7c24ab92033763b4a9ba832820d47e8ec8caf50d2a51",
        "9ed946af3bb3db48056d4269590b05c0c0dfa0daa08e32349e106a44e9c9c0df",
    ),
}
changed = []
for name, allowed in versions.items():
    installed = digest(live / name)
    candidate = staging / name
    if installed not in allowed:
        raise SystemExit(f"Незнакомая версия {name}. Обновление остановлено.")
    if digest(candidate) != allowed[0]:
        raise SystemExit(f"Контрольная сумма {name} не совпала. Обновление остановлено.")
    compile(candidate.read_bytes(), name, "exec")
    if installed != allowed[0]:
        changed.append(name)
(staging / "changed").write_text("".join(name + "\n" for name in changed))
PY

mapfile -t changed < "$scratch/changed"
if (( ${#changed[@]} == 0 )); then
    echo "Core уже обновлён."
    exit 0
fi
if [[ "${1:-}" == "--check" ]]; then
    printf 'Проверен файл для обновления: %s\n' "${changed[@]}"
    exit 0
fi

backup=$(mktemp -d "$core_dir/backup-return-v04.XXXXXXXX")
for file in "${changed[@]}"; do
    cp -p "$core_dir/app/$file" "$backup/$file"
done
replace_core_file() {
    local source="$1" destination="$2" temporary
    temporary=$(mktemp "${destination}.new.XXXXXXXX")
    if cp --attributes-only --preserve=mode,ownership "$destination" "$temporary" &&
       cat "$source" > "$temporary" && mv -f "$temporary" "$destination"; then
        return 0
    fi
    rm -f -- "$temporary"
    return 1
}
restore_core_backup() {
    for file in "${changed[@]}"; do
        replace_core_file "$backup/$file" "$core_dir/app/$file" || return 1
    done
}
for file in "${changed[@]}"; do
    if ! replace_core_file "$scratch/$file" "$core_dir/app/$file"; then
        restore_core_backup
        echo "Не удалось обновить $file. Восстановлены файлы из $backup." >&2
        exit 1
    fi
done
if ! docker restart "$container"; then
    restore_core_backup
    echo "Перезапуск не удался. Файлы восстановлены из $backup." >&2
    exit 1
fi
echo "Резервная копия исходников: $backup"

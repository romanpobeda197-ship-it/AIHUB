#!/usr/bin/env bash
# Install Core 0.5 routing on the Telegram deployment. Model assignment is opt-in.
set -euo pipefail
umask 077

revision=${1:-}
mode=${2:---check}
models=${3:-}
if [[ ! "$revision" =~ ^[0-9a-f]{40}$ || ! "$mode" =~ ^--(check|apply)$ ||
      ( -n "$models" && "$models" != --set-models ) || $# -gt 3 ]]; then
    echo "Используй: bash upgrade_core_v05.sh COMMIT [--check|--apply] [--set-models]" >&2
    exit 2
fi

core_dir=/opt/aihub/telegram-release
container=kaithub-core-telegram
files=(model_catalog.py model_gateway.py usage.py WorkExportSans.ttf WorkExportSans-LICENSE.txt work_documents.py admin_api.py rhythm.py rhythm_providers.py server_v020.py)
scratch=$(mktemp -d)
rollback=0
backup=""

replace_file() {
    local source="$1" destination="$2" temp reference
    reference="$destination"
    if [[ ! -e "$reference" ]]; then reference="$core_dir/app/admin_api.py"; fi
    temp=$(mktemp "${destination}.new.XXXXXXXX") || return
    if cat "$source" > "$temp" &&
       chmod --reference="$reference" "$temp" &&
       chown --reference="$reference" "$temp" &&
       mv -f "$temp" "$destination"; then
        return 0
    fi
    rm -f -- "$temp"
    return 1
}

cleanup() {
    local status=$?
    if [[ -n "$backup" ]]; then
        rm -f -- "$backup/core.db.partial" || status=1
    fi
    if (( rollback )); then
        echo "Ошибка обновления. Восстанавливаю исходники из $backup." >&2
        for file in "${files[@]}"; do
            if [[ -f "$backup/$file" ]]; then
                replace_file "$backup/$file" "$core_dir/app/$file" || status=1
            else
                rm -f -- "$core_dir/app/$file" || status=1
            fi
        done
        docker restart "$container" >/dev/null || status=1
    fi
    rm -rf -- "$scratch"
    exit "$status"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

docker inspect --format '{{range .Mounts}}{{println .Source .Destination}}{{end}}' "$container" |
    grep -Fx "$core_dir/app /app" >/dev/null

if [[ "$mode" == --apply ]]; then
    exec 9>"$core_dir/.upgrade-core-v05.lock"
    flock -n 9
fi
docker exec "$container" python3 -c 'import httpx, starlette.responses'

for file in "${files[@]}" configure_model_tiers.py; do
    curl -fsSL --proto '=https' --proto-redir '=https' --max-time 30 \
        "https://raw.githubusercontent.com/romanpobeda197-ship-it/AIHUB/$revision/integration/core_v020/app/$file" \
        -o "$scratch/$file"
done

python3 - "$core_dir/app" "$scratch" <<'PY'
from hashlib import sha256
from pathlib import Path
import sys

live, staging = map(Path, sys.argv[1:])
known = {
    "server_v020.py": ("b9895bf14742fe7a6b1595ef9ecf5692f52cba576c69fd1d331fe68c3cbce7d8",),
    "rhythm.py": (
        None,
        "232484aee90fc23e763d861c8ba2c2425fcf50863389c5c2de5122d110156fec",
        "1e30e94969be2ab63921eed30f948c5512b23870c36fe2158888be723deef3ff",
        "090113744f59813d02d5e63df58a42ca55bda9727aa975babb4462eb12a411c2",
        "8a4d59ddad04fb36866de1b8642c37a73f842607d50e7e113e33b200ec30d18f",
    ),
    "rhythm_providers.py": (
        None,
        "fe9630e6321d962fe1038166d0ef652cc0f8b6defad74d3f53d71e6dc3143903",
        "e3ce46d36f50241141493b8fa890990e4326a0159d95e5f70555ea4f18b38cf3",
        "0ce510248d8375a3fa1864fea785ef251e8008e69fdc1bcc239c5429adbaa0f3",
        "22e13c076514c63f95f90156526a52a259e31b441a75afc42691ba0fec00332f",
        "b42b0415fb0a57d17d0b543fe49ec723985866ac64e3e4a2eb19e77966e22657",
    ),
    "work_documents.py": (
        None,
        "23c43e76dff6400f5558409dd52c80f990a4571863fa677a9fdbe5da85ef97ef",
        "9096636330570b97f2215ffbdfbbde86ab81570e181f516b0c8f4caeee733510",
    ),
    "WorkExportSans.ttf": (None,),
    "WorkExportSans-LICENSE.txt": (None,),
    "usage.py": ("ff8d57ef191d1c5b7bdf24acbdd9de6f974c238be9d163c13b70c8c78d00cc47",),
    "admin_api.py": (
        "1aa88383334e50a80cad662bf87d6107e8bb99d81667964947129c858ee1ccfe",
        "d1053e3d2e4079a659f170f2bb0b636fc030f839a11758f504895f1953bf2368",
        "e2b087d33b9f9ed1a02e50a3383d925fcfd1cc9522ded18fa0d8fe4763c605f3",
        "c84191d6209cf853a9a4e628afd4aef39da166926cba1827248707724a77d3f9",
        "9d9c5bfd3f4f47073f82269317a0d50d0c92233dd2c9a296473f7e1488b203a4",
        "040dfe8f51fb8f3b9ee7b1186ac5e709387b31e24b374bf9bf50feeb131cb31c",
    ),
    "model_catalog.py": (
        "615efe004b196d72762c483597e4eae6b4bff471d6ce4c931019f1a1709136e8",
        "4f8030773a32e5ef5e4ccdf2f8b8ae1c0df1e870d4b1c75bfdaa1c6912943c03",
        "cc2a7be6593f2210a8962448e6e5240a21ae53968b103006d23066ca8742888d",
        "ed4d7c54ca1f09e5a05cc7061705a579f9a02de1c130b32315007afbadfacf41",
    ),
    "model_gateway.py": (
        "c4045c196800de1f3666588c5081deab61b46488d002ae9157337ba07d22a432",
        "2794c6ea485a1b4d040d0dda654e0fc91a2244cebad3f518739d4281c3f8007e",
        "23546abfa37ef6bcb2b5c1124949caa38c7af99aedfba259e3948e9872c3e3cb",
        "9082ee54c383b10854b6a5f683ee477878010ab7cac1908f09b0e700b0f785ab",
        "c06c2f799806aa54d3ecfa552076c5d24d164499cf3e0c5fa016c359a5d96594",
        "fd9bedfaf8aee6b99da14280b981b21cce2ee2d5543fb849ba73e6bdfce0b5f0",
        "6318af95ff2cedbcc9982172b765004edce5e2d454e4232bfdc54b36ed38bc11",
    ),
}

def digest(contents):
    return sha256(contents.rstrip(b"\r\n")).hexdigest()

for name, versions in known.items():
    installed = live / name
    candidate = (staging / name).read_bytes()
    if installed.is_symlink():
        raise SystemExit(f"Ожидался обычный файл: {name}")
    current = digest(installed.read_bytes()) if installed.is_file() else None
    if (installed.exists() and not installed.is_file()) or current not in (*versions, digest(candidate)):
        raise SystemExit(f"Незнакомая версия {name}. Обновление остановлено.")
    if name.endswith(".py"):
        compile(candidate, name, "exec")
compile((staging / "configure_model_tiers.py").read_bytes(), "configure_model_tiers.py", "exec")
PY

docker exec "$container" python3 -c 'import docx, openpyxl, reportlab'

if [[ "$mode" == --check ]]; then
    echo "Файлы Core проверены. Для обновления используй --apply."
    exit 0
fi

# Check all provider IDs and options before changing the service or its catalog.
if [[ "$models" == --set-models ]]; then
    docker exec -i -w /app "$container" python3 - --verify < "$scratch/configure_model_tiers.py"
fi

backup=$(mktemp -d "$core_dir/backup-core-v05.XXXXXXXX")
for file in "${files[@]}"; do
    if [[ -f "$core_dir/app/$file" ]]; then
        cp -p "$core_dir/app/$file" "$backup/$file"
    fi
done
# Read the snapshot from the same container process that created it.
# The Docker archive API may not see files on a container's tmpfs mount.
docker exec -i "$container" python3 - > "$backup/core.db.partial" <<'PYTHON'
from contextlib import closing
from pathlib import Path
import os
import shutil
import sqlite3
import sys
import tempfile

source = Path(os.environ.get("AIHUB_DB", "/data/memory-v020-test.db")).resolve().as_uri() + "?mode=ro"
with tempfile.TemporaryDirectory(prefix="kaithub-core-v05-") as directory:
    snapshot = Path(directory) / "core.db"
    with closing(sqlite3.connect(source, uri=True)) as source_db, closing(sqlite3.connect(snapshot)) as backup_db:
        source_db.backup(backup_db)
    with snapshot.open("rb") as copy:
        shutil.copyfileobj(copy, sys.stdout.buffer)
PYTHON

python3 - "$backup/core.db.partial" <<'PYTHON'
from contextlib import closing
from pathlib import Path
import sqlite3
import sys

uri = Path(sys.argv[1]).resolve().as_uri() + "?mode=ro"
with closing(sqlite3.connect(uri, uri=True)) as db:
    if db.execute("PRAGMA quick_check").fetchall() != [("ok",)]:
        raise SystemExit("Резервная копия SQLite не прошла проверку.")
PYTHON
mv -- "$backup/core.db.partial" "$backup/core.db"

rollback=1
for file in "${files[@]}"; do
    replace_file "$scratch/$file" "$core_dir/app/$file"
done
docker restart "$container" >/dev/null
docker exec -i -w /app "$container" python3 - <<'PY'
from contextlib import closing
from pathlib import Path
import os
import sqlite3
import time

import httpx
import work_documents

work_documents.find_pdf_font()
uri = Path(os.environ.get("AIHUB_DB", "/data/memory-v020-test.db")).resolve().as_uri() + "?mode=ro"
base = "http://127.0.0.1:8090/api/v1"
protected = ("me", "models", "admin/models", "rhythm")
with httpx.Client(timeout=2, trust_env=False) as client:
    for _ in range(12):
        try:
            with closing(sqlite3.connect(uri, uri=True)) as db:
                db.execute("SELECT routing_role FROM model_catalog LIMIT 0")
                db.execute("SELECT status FROM usage_logs LIMIT 0")
                db.execute("SELECT id FROM work_documents LIMIT 0")
                db.execute("SELECT id FROM rhythm_tasks LIMIT 0")
                db.execute("SELECT stage FROM rhythm_runs LIMIT 0")
            # BearerGate handles all three requests before any account or admin handler.
            statuses = {path: client.get(f"{base}/{path}").status_code for path in protected}
            # An empty exchange request reaches a public handler without creating a session.
            exchange = client.post(f"{base}/auth/telegram/exchange", json={}).status_code
            if all(status == 401 for status in statuses.values()) and exchange == 400:
                print("Core прошёл проверку HTTP и схемы SQLite.")
                break
            failure = ", ".join(f"{path}={status}" for path, status in statuses.items())
            failure += f", auth/telegram/exchange={exchange}"
        except sqlite3.Error as error:
            failure = f"SQLite: {getattr(error, 'sqlite_errorname', type(error).__name__)}"
        except httpx.HTTPError as error:
            failure = f"HTTP: {type(error).__name__}"
        time.sleep(1)
    else:
        raise SystemExit(f"Core не прошёл проверку после перезапуска ({failure}).")
PY
if [[ "$models" == --set-models ]]; then
    docker exec -i -w /app "$container" python3 - --assign < "$scratch/configure_model_tiers.py"
fi
rollback=0
echo "Core отвечает. Резервная копия исходников и SQLite: $backup"

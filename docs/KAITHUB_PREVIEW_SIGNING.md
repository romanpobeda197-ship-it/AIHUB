# Постоянная подпись KaitHUB Preview

Пакет Preview сохраняет идентификатор `pro.nrtstudio.kaithub.preview`.
Сборки из рабочей ветки `codex/kaithub-v04-session` используют один ключ.

## Создание ключа на VPS

В Termius под root:

```bash
(
  set -eu
  umask 077
  dir=/root/.kaithub-signing
  key="$dir/KaitHUB-preview.p12"
  install -d -m 700 "$dir"
  if [ -e "$key" ] || [ -L "$key" ]; then
    echo "Ключ уже существует: $key"
    exit 0
  fi
  if ! command -v keytool >/dev/null; then
    apt-get update
    apt-get install -y --no-install-recommends openjdk-21-jre-headless
  fi
  keytool -genkeypair -storetype PKCS12 -keystore "$key" \
    -alias kaithub-preview -keyalg RSA -keysize 3072 -validity 10000 \
    -dname 'CN=KaitHUB Preview, O=KaitHUB'
  chmod 600 "$key"
  echo "Ключ создан: $key"
)
```

Введи и подтверди пароль, который запросит `keytool`. Сохрани пароль и защищённую
резервную копию файла вне VPS и GitHub. Для резервной копии можно скачать файл
по SFTP. Повторный запуск команды не заменяет существующий ключ.

## Секреты GitHub

Открой [настройки секретов Actions](https://github.com/romanpobeda197-ship-it/AIHUB/settings/secrets/actions)
из аккаунта владельца репозитория и создай два секрета:

| Имя | Значение |
| --- | --- |
| `KAITHUB_PREVIEW_KEYSTORE_B64` | Содержимое файла ключа в Base64 |
| `KAITHUB_PREVIEW_STORE_PASSWORD` | Пароль, заданный в `keytool` |

Чтобы получить одну строку Base64, выполни в Termius и скопируй строку
непосредственно в поле секрета GitHub:

```bash
base64 -w 0 /root/.kaithub-signing/KaitHUB-preview.p12; printf '\n'
```

После сохранения замени секрет в буфере обмена обычным текстом. Не присылай
Base64, файл ключа или пароль в чат.

## Активация и проверка

После сохранения секретов перенести `codex/stable-preview-signing` в
`codex/kaithub-v04-session`. Сборка прекращается, если ключ или пароль отсутствуют.
Для каждого нового запуска номер APK равен `201 + GITHUB_RUN_NUMBER`.

Сверь отпечаток сертификата в `kaithub-v04-build-evidence/apk-signing.txt`
с выводом на VPS:

```bash
keytool -list -v -storetype PKCS12 -keystore /root/.kaithub-signing/KaitHUB-preview.p12 -alias kaithub-preview
```

После проверки первого подписанного APK удалить прежний Preview с временной
подписью потребуется один раз. Удаление стирает локальные чаты и настройки.
Серверная память Core сохранится и будет доступна после входа тем же Telegram
аккаунтом. Для проверки обновления нужен второй отдельный запуск, который выдаст
тот же сертификат и больший код версии.

# Постоянная подпись KaitHUB Preview

Рабочая ветка: `codex/kaithub-v04-session`. Пакет Preview:
`pro.nrtstudio.kaithub.preview`. Google Play App Signing относится к публикации
в Google Play. Для APK из GitHub Actions нужен собственный постоянный ключ.

## Один раз на ASUS

1. В PowerShell проверь `"C:\Program Files\Android\Android Studio\jbr\bin\keytool.exe"`.
   Если Android Studio установлена в другом месте, найди её `jbr\bin\keytool.exe`.
2. Выполни (пароль придумай сам; в чат его не присылай):

```powershell
$keytool = "C:\Program Files\Android\Android Studio\jbr\bin\keytool.exe"
& $keytool -genkeypair -keystore "$env:USERPROFILE\KaitHUB-preview.p12" -storetype PKCS12 -alias kaithub-preview -keyalg RSA -keysize 3072 -validity 10000 -dname "CN=KaitHUB Preview, O=KaitHUB"
```

3. Сохрани файл `KaitHUB-preview.p12` и пароль в надёжном месте вне GitHub.
   Потеря ключа означает потерю возможности обновлять установленные Preview APK.
4. В GitHub → Settings → Secrets and variables → Actions → New repository secret
   добавь четыре секрета:

| Имя | Значение |
| --- | --- |
| `KAITHUB_PREVIEW_KEYSTORE_B64` | Base64 содержимого `.p12` (команда ниже копирует в буфер) |
| `KAITHUB_PREVIEW_STORE_PASSWORD` | Пароль хранилища |
| `KAITHUB_PREVIEW_KEY_ALIAS` | `kaithub-preview` |
| `KAITHUB_PREVIEW_KEY_PASSWORD` | Пароль ключа (для PKCS12 тот же пароль) |

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("$env:USERPROFILE\KaitHUB-preview.p12")) | Set-Clipboard
```

Никогда не отправляй Base64 ключа и пароли в чат или коммит. После добавления
секретов очисти буфер обмена, скопировав обычный текст.

## Активация

После настройки секретов перенести подготовленную ветку в
`codex/kaithub-v04-session`. CI откажется выпускать APK при отсутствии
секретов или файла ключа; автоматического возврата к случайной debug-подписи
нет. Он сохраняет сертификат APK в `kaithub-v04-build-evidence/apk-signing.txt`
и каждый запуск увеличивает `versionCode` как `201 + GITHUB_RUN_NUMBER`.

Уже установленный Preview подписан временным debug-ключом. APK с новым ключом
нельзя установить поверх него; **один раз** понадобится удалить старый Preview,
затем установить подписанный. В текущей установке только тестовые данные,
но удаление сотрёт их локальную копию. Серверная память Core сохранится и
станет доступна после нового входа через Telegram. Новые APK, подписанные
этим же ключом и с большим `versionCode`, ставятся поверх без удаления данных.

Прежде чем удалять старый Preview, сверь SHA-256 сертификата в
`kaithub-v04-build-evidence/apk-signing.txt` с выводом команды:

```powershell
& $keytool -list -v -keystore "$env:USERPROFILE\KaitHUB-preview.p12" -alias kaithub-preview | Select-String "SHA256"
```

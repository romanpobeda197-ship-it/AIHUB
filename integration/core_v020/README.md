# KaitHUB Telegram sign-in for AIHUB Core v0.2

This directory contains a Core v0.2 source snapshot from the supplied November
archive, with the Telegram OIDC integration in `app/`. **It is not deployed** to
the VPS, and the Android app has no sign-in screen yet. Compare the source in
`app/` with the current `/opt/aihub/v020-release/app/` before replacing live
files. Never copy the archived database, owner MCP token or local secrets.

The new flow is `POST /api/v1/auth/telegram/start` (returns a browser URL and
random poll token), `GET /api/v1/auth/telegram/callback` (Telegram code exchange,
signed ID-token verification, one-time state and nonce), then
`POST /api/v1/auth/telegram/exchange` with the poll token (pending or one account
token). The browser URL and callback HTML contain no KaitHUB bearer token. A
Telegram OIDC `sub` is used as the account identity; it may differ from the
optional `profile.id` and may be longer than sixteen digits.

Before enabling on the server:

1. Register the exact redirect URI
   `https://aihub.nrtstudio.pro:9443/api/v1/auth/telegram/callback` in BotFather.
   The Trusted Origin field removes the port in BotFather; it is not used by
   this server-side Authorization Code flow.
2. Add `PyJWT[crypto]>=2.10,<3` to the Core image dependencies and rebuild the
   image. The source bind mount alone cannot add this dependency.
3. Configure `AIHUB_TELEGRAM_CLIENT_ID`, `AIHUB_TELEGRAM_CLIENT_SECRET` and
   `AIHUB_PUBLIC_ORIGIN=https://aihub.nrtstudio.pro:9443` as private container
   environment variables. Keep the Client Secret out of GitHub, logs and chat.
4. Back up the live Core source and database, compare the live files with this
   snapshot, deploy the changed Python sources and restart Core. Compare the
   live Caddyfile with `caddy/Caddyfile`; the supplied archive routes only
   `/mcp`, so `/api/v1/*` must be proxied to Core as well. The new
   `telegram_login_attempts` table is created on startup. Confirm that existing
   `/api/v1/me`, `/mcp` and admin policies still reject unauthenticated calls.
5. Connect Android to `start`, open its `authorization_url` in the external
   browser, and poll `exchange` until complete or expired. After receiving the
   account token, validate `GET /api/v1/me` before activating the account graph.

Core still lacks server-side account logout and account graph integration in
Android. No claim is made that this change enables a live login today.

Run the local tests without a live Telegram secret or server:

```sh
cd integration/core_v020
python3 -m unittest -q test_telegram_oidc.py test_telegram_auth.py
```

# KaitHUB Telegram sign-in for AIHUB Core v0.2

This directory contains a Core v0.2 source snapshot from the supplied November
archive, with the Telegram OIDC integration in `app/`. Compare the source in
`app/` with the current `/opt/aihub/v020-release/app/` before replacing live
files. Never copy the archived database, owner MCP token or local secrets.

The new flow is `POST /api/v1/auth/telegram/start` (returns a browser URL and
random poll token), `GET /api/v1/auth/telegram/callback` (Telegram code exchange,
signed ID-token verification, one-time state and nonce), then
`POST /api/v1/auth/telegram/exchange` with the poll token (pending or one account
token). The browser URL and callback HTML contain no KaitHUB bearer token.
When Android requests a return link, the confirmed callback tries to reopen
KaitHUB and offers a button if the browser blocks it. The fixed return link
contains no login data. Telegram OIDC `sub` is used as the account identity.
It may differ from the optional `profile.id` and may be longer than sixteen
digits. Core saves the display name and Telegram CDN avatar from the
verified ID token after the app redeems the session. The account's
authenticated `/api/v1/me` exposes those fields when available. Earlier
accounts fill them on the next verified Telegram sign-in.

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
5. In Android, open Settings → KaitHUB account and confirm Telegram sign-in in
   the browser. The app validates `GET /api/v1/me` before saving the session.
   Core initializes the usage tables at startup so this request also works for
   databases that do not yet have usage counters.
6. Confirm that `POST /api/v1/auth/logout` returns 204 with the current account
   bearer token, then verify the same token gets 401 from `GET /api/v1/me`.
   The logout route also revokes the session's delegated MCP token.
   Other sessions remain valid.
7. With the updated `app/auth.py` and `app/admin_api.py`, Core creates the
   `session_mcp_tokens` table on startup. Call `POST /api/v1/auth/mcp-token`
   with an account bearer token to obtain `access_token`, `expires_at`,
   and `scope: "mcp"`. Use the new token only for `/mcp`. It lasts up to
   five minutes, and reissuing it invalidates the previous token from that
   account session. Verify that a different account cannot read its memory.
   Android still needs to connect this credential to the account-specific
   chat runtime.

Run the local tests without a live Telegram secret or server:

```sh
cd integration/core_v020
python3 -m unittest -q test_telegram_oidc.py test_telegram_auth.py
```

## Moxy scheduled tasks

Deploy the matching Android preview and Core revision with
`upgrade_core_v05.sh COMMIT --apply`. The Core runs jobs independently of the
Android process. Times use the timezone stored with each task. The Moxy task
board shows the reported stage of the active run when Core supplies it.
**Run again** in an eligible result opens a one-time run for review with the
task's current settings and keeps the original schedule. Pause applies to
future launches. The already-running job continues on Core.

In the Moxy chat, a tool-capable model can use the account's connected chat tools
for immediate work. For a background or scheduled request, it can send the user's
message to Core directly. Core uses its model to plan the task, verifies access and
provider availability before saving, and accepts at most one task per chat
message per account. Moxy can fetch actual task status and recent results from
Core in chat. Mail, publishing and chat-only connections are outside the Core
worker's tool set.

Android uses a
periodic WorkManager sync for result notifications, so delivery can lag behind
the actual run, especially while the phone is offline or idle.

The existing TeamoRouter chat key powers the planner and each new run. Moxy
prefers the enabled `gemini-4-hydrogen-free` entry in the Core model catalog
and uses the administrator's economy route if that entry is unavailable.
Configure the enabled economy route before using Moxy.

Without a Brave key, news tasks use public AI-industry RSS and Atom feeds
(TechCrunch, Ars Technica, The Verge and Habr). The model selects relevant
stories published in the last 24 hours and the result includes their original
links. With a Brave key, the existing web search supports topics beyond those
feeds. Both modes use the Core's existing chat model for the summary. To smoke-test
RSS, leave Brave unconfigured, choose a News task about the AI industry and
select Run now. Open the result in Moxy. A scheduled test can use 09:00
and the Europe/Moscow timezone.

The Web search task uses Yandex Search API when both its key and folder ID are
configured. If Yandex is unconfigured, it can use an existing Brave key.
Moxy's Calculate tasks use the same arithmetic evaluator as Work. A saved
text result can be exported as TXT, PDF, or DOCX from the results screen.

Use the same owner-only secret file permissions as `.kaithub-private/teamorouter.key`.

| Integration | Environment variable | File relative to Core's `app/` |
| --- | --- | --- |
| Brave Search for broader web search (optional) | `KAITHUB_RHYTHM_BRAVE_KEY` | `.kaithub-private/rhythm-brave.key` |
| Yandex Search API key with `yc.search-api.execute` | `KAITHUB_RHYTHM_YANDEX_KEY` | `.kaithub-private/rhythm-yandex.key` |
| Yandex Search API folder ID | `KAITHUB_RHYTHM_YANDEX_FOLDER_ID` | `.kaithub-private/rhythm-yandex-folder.id` |
| OpenAI image generation | `KAITHUB_RHYTHM_IMAGE_KEY` | `.kaithub-private/rhythm-image.key` |

`KAITHUB_RHYTHM_IMAGE_MODEL` defaults to `gpt-image-1`. VK tasks prepare a post
and save its generated images in the account's private results. The owner can copy
the text and save the images in Android. Without an image key, a VK task still
produces a text draft.

Administrators have Moxy access. After payment is verified, an administrator or
the billing integration grants access with
`PUT /api/v1/admin/rhythm/access`, authenticated by an administrator account
session. Send `{"user_id":"<KaitHUB account UUID>","enabled":true}`. Send
`"enabled":false` to revoke access. The scheduler checks this grant before
claiming a task. This integration does not process payments.

### Android verification

- In a signed-in chat, use **Search** over the composer. Choose the app's
  search provider or built-in model search, depending on the selected model.
  Ask for a recent item and inspect the search action and returned source links.
  Account search settings belong to that account. The Core credentials above
  enable scheduled jobs separately.
- Open **Moxy** and run a test task. Check its reported stage, the history
  entry and the notification. Open a daily result and use **Run again** to
  confirm that its next scheduled time stays the same.
- Switch between two accounts and check that each sees its own tasks and
  results. Toggle **Moxy animations** in interface settings, then check light
  and dark themes, background/resume, and the launcher icon and splash on a
  circular or rounded launcher mask.

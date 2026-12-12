# Telegram login: Core v0.2 integration

Telegram OIDC reference: https://core.telegram.org/bots/telegram-login

`telegram_oidc.py` verifies signed Telegram ID tokens for `@KaitHub_bot` before
the existing `registration.login_verified_identity(db, "telegram", user_id)`.
It is **not deployed** and is **not a public login endpoint**. The protected
Core currently rejects unauthenticated requests at `BearerGate`.

The next server change must add a narrowly exempted login start/callback route,
server-generated one-time state + nonce, PKCE S256, authorization code exchange
over HTTPS, bounded timeouts and a callback that calls this verifier. The
BotFather client secret stays only on Core. Consume state once before issuing
the KaitHUB token and publish only a short-lived one-time redemption code to
the Android app, never put the account Bearer token in a URL. Require expiry,
scope and server-side revocation for the resulting session. Do not copy the
owner's MCP credentials into the app.

The new dependency for Core is `PyJWT[crypto]>=2.10,<3`; install it into the
Core image only when the callback integration is ready. `jwks_client` must be
constructed with `jwt.PyJWKClient(TELEGRAM_JWKS, timeout=5)` and reused across
requests. No files on the live VPS are changed by this repository commit.

Run the isolated tests with:

```sh
cd integration/core_v020
python3 -m unittest -q test_telegram_oidc.py
```

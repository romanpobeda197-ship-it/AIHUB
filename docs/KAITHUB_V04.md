# KaitHUB v0.4 — session foundation

## Verified baseline (2026-12-06)

- Android repository: `romanpobeda197-ship-it/AIHUB`, `master`,
  `b7b84d80cfc0e8a9c5823af15d3e8a4181a83901`.
- Android `versionName=3.3.1`, `versionCode=198`; these are upstream app versions,
  not AIHUB Core/product versions. Application ID and signing are unchanged.
- Successful baseline job: https://github.com/romanpobeda197-ship-it/AIHUB/actions/runs/46537690909
  with `rikkahub-baseline-debug` artifact. Its workflow checks out upstream
  `2435dbdf4690fe26d424b8d1ab778bcde9c6cd75`, not the triggering fork SHA.
- Latest checked Daily Build run 47583324765: check succeeded, build skipped.
- No KaitHUB auth implementation found in current Android code. Provider OAuth,
  local web authentication and AiHubMix are separate features.
- Backend contract below was checked against selected source files in the
  2026-11-29 v0.2.0 archive, not the live VPS. No secrets/databases extracted.
- User confirms OTP provider has not been selected. Live server origin remains unknown.

## Implemented in this branch

Files under `app/src/main/java/me/rerere/rikkahub/data/kaithub/`:

1. `KaitHubAccountApi.kt`: HTTPS-origin-only profile transport and DTOs matching
   the archived `/api/v1/me`; dedicated HTTP client without provider interceptors,
   automatic redirects, response logging or cookies. Bounded response and timeout.
2. `AndroidKaitHubSessionStore.kt`: AES-GCM with an Android Keystore key; ciphertext
   in `noBackupFilesDir`, separate from settings and settings export. Atomic writes.
3. `KaitHubSessionRepository.kt`: verify before persistence, reject expired sessions,
   clear rejected credentials, avoid stale profiles on network failure and serialize
   profile/logout transitions. Local clear is explicitly NOT server revocation.
4. Unit tests for profile contract, HTTP errors, expiry, replacement, network errors,
   logout races, origin validation and secret redaction.
5. `.github/workflows/kaithub-v04.yml`: builds the checked-out fork commit, runs
   targeted tests and debug APK build using existing Firebase secret. Does not publish
   a release or change signing. The original baseline workflow is retained.

This is a foundation, not a finished login feature. These classes are deliberately
not wired into UI, chat, backups, existing provider accounts or MCP. No public token
entry screen, fabricated OTP endpoint or hardcoded server/owner token is introduced.
Android Keystore round-trip/corruption/reinstall behaviour still needs device tests.

## Existing API (archive, must verify on VPS)

`GET /api/v1/me`, `Authorization: Bearer <account-token>`:

```json
{
  "account": {"user_id":"opaque-id", "username":"name", "role":"user", "scope":"account"},
  "usage": {"limit":100, "used":2, "remaining":98, "reset_at":1796601600}
}
```

Usage counts daily tool calls, not LLM tokens or rubles. MCP tools remain at `/mcp`;
user identity comes from the token. Do not copy the account token to user-editable,
exportable MCP settings. The Android session requires an explicit expiry; this must
come from the future login response, not an assumed 30-day lifetime.

## Account API for v0.4

| Method/path | Request | Result |
|---|---|---|
| POST `/api/v1/auth/phone/start` (planned) | `phone` (E.164) | `challenge_id`, `expires_at`, `retry_after` |
| POST `/api/v1/auth/phone/verify` (planned) | `challenge_id`, `code` | `access_token`, `expires_at`, `token_type=Bearer` |
| POST `/api/v1/auth/logout` | account Bearer | revoke current session and its MCP child tokens, 204 |
| POST `/api/v1/auth/mcp-token` | account Bearer | short-lived `access_token`, `expires_at`, `scope=mcp` |

Logout and MCP credential issuance are in the Core source. A production rollout
must deploy the Core changes before the client uses the new endpoint. Android
still needs to bind the delegated credential to the active chat runtime.

Times are Unix seconds. Error codes should distinguish invalid/expired code (400),
invalid session (401), denied account (403), throttling (429 with Retry-After) and
provider outage (503). Start/verify must enforce attempt, phone and IP limits,
challenge expiry, one-time consumption and trusted provider confirmation before
calling `login_verified_identity`. Never accept identity from client phone alone.
Do not add refresh until the backend implements rotation and revocation semantics.

## Next implementation sequence

1. Confirm VPS origin/current source and real OTP provider/costs. Validate this draft
   against the actual auth service, if one exists. No production deployment yet.
2. Implement provider-backed challenge/verify and related session revocation in the
   backend; retain current memory SQL isolation and existing MCP routes.
3. Add `KaitHubAccountPage`/ViewModel via the existing settings navigation, CardGroup
   and Koin modules. Show phone verification, profile/tool limits and explicit logout.
4. Before enabling account switching, namespace or gate local chat/memory by account;
   decide how existing guest data remains accessible without leaking to another login.
5. Connect per-session MCP credentials at connection time, cancel in-flight calls and
   clear account-owned cached tool/profile data on logout. Never overwrite manual MCP.
6. Run two-account isolation, expiry/revocation, network and Android Keystore tests;
   build/install the fork APK and verify update/signing compatibility separately.

## Validation

Local Gradle bootstrap could not download Gradle 9.6.0 (`Network is unreachable`).
Tests and APK must be confirmed by this branch's GitHub Actions run; source inspection
or a successful upstream baseline is not proof that the new branch builds.

GitHub write attempt: connector `create_branch` returned HTTP 403, `Resource not
accessible by integration`; shell push has no credentials. Browser is signed out.
No remote branch, PR, new CI run or APK has been created. The source change is
preserved as a patch against the baseline SHA above. Grant the GitHub connection
write access to this repository (including workflows) before continuing CI.

## Account isolation finding

`AppDatabaseFactory` opens one fixed `rikka_hub` database. `ConversationRepository`,
`MemoryRepository`, FTS, file storage and `ChatService` are application-wide
singletons. The current schema has assistant identifiers but no KaitHUB account
identifier. Showing a second account with these repositories would expose the
first account’s local data. The next patch adds a fail-closed account switch
boundary and a DAO count for local memory. It does not claim per-account isolation
or enable account UI. A proper implementation must cover the database, message
attachments, FTS, backup/export, live sessions and settings together.

## Next storage preparation

`AccountStorageNamespace` derives deterministic opaque names for a future
per-account Room database and file root from the server-verified user_id. Guest
continues using the existing `rikka_hub` database. The namespace is not yet
connected to `AppDatabaseFactory` or `FilesManager`: switching the database
without restarting the current application-wide singletons would be unsafe.
The next integration must create an account-scoped component graph, close the
old graph on switch, and carry file paths, FTS, backup and in-flight work with it.

`AccountLocalStore.open(context, verifiedUserId)` now constructs a distinct Room
connection and private files root for an already verified account. Its owner
closes the connection. No active Koin binding uses this yet; the existing
application continues to use its guest database and paths. Before binding it,
all consumers of `context.filesDir`, settings, backup, FTS, workspaces and
in-flight tasks must receive an account-specific context/graph. The caller must
only supply `user_id` returned from a verified server profile.

`FilesManager` now accepts an explicit `filesRoot` and resolves managed uploads,
images, scans, and deletions under that root. The default remains the existing
guest files directory, so current users keep their data paths. An account graph
can pass `AccountLocalStore.filesRoot` together with a repository built from
that account's database. This parameter is not wired into the live app yet.
Managed file paths are resolved canonically inside that root; traversal,
absolute paths and symlinks escaping it are rejected before file access.

`AccountLocalStore.filesManager` now pairs the account database's managed-file
DAO with its file root and a dedicated coroutine scope. `shutdown()` cancels
and joins account-owned file writes before closing Room; `close()` is the
synchronous adapter. The live chat graph still uses its guest singletons and
must switch as a unit before chat can use authenticated storage.

`ChatDraftStore` now accepts the same account root, and `AccountLocalStore`
constructs it with that account's `FilesManager`. Existing guest drafts remain
in the original directory. Draft cleanup may delete only file URLs that
resolve within the active file root; imported or stale URLs outside it are
ignored. A future graph switch must stop active draft calls before closing
the account store.

`WorkspaceStorageFactory` now builds the workspace directory and every PRoot
mount from one file root. The guest Koin binding still passes the original
application directory; `AccountLocalStore.workspaceManager` passes its private
account directory. Before enabling account switching, active shells, terminal
sessions, workspace repositories and tools must stop before disposing the old
graph. The existing backup/export and startup restore remain guest-only and
must not be attached to an account graph until their database, settings and
file scope are changed together.
`BackupManager` now refuses a non-guest Room database before writing or
staging a legacy archive, so a future DI change cannot silently combine an
account database with guest settings and attachments. Account backup and
restore need their own archive format and startup transaction before the
account graph is made active.
Telegram sign-in and session restore validate the Core profile and open that
account's Room database before publishing it in the account page. Sign-out,
expiration on restore, and rejection close the private store. Each opening
issues a new access handle, so closing and reopening the same account cannot
reactivate an earlier screen’s handle.

The current chat and MCP bindings still use the guest graph. Their entry points
and workers must switch together before the account store can power the main UI.

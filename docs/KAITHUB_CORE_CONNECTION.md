# KaitHUB Core connection checkpoint

## Observed on 2026-12-11

User-provided MCP URL: `https://aihub.nrtstudio.pro:9443/mcp`.
Candidate account API origin: `https://aihub.nrtstudio.pro:9443`.

Unauthenticated HTTPS GET requests, with certificate verification enabled and
without following redirects, returned:

| Path | Status | Body |
| --- | --- | --- |
| `/api/v1/me` | 401 | `Unauthorized` |
| `/openapi.json` | 401 | `Unauthorized` |
| `/kaithub-route-check-not-found` | 401 | `Unauthorized` |

The unknown-path control also returns 401. Thus reachability is confirmed, but
the presence of the profile route and the deployed Core version are NOT verified.
A common authentication layer may reject requests before route resolution.
Do not infer that the archived account API exists on this listener, or reuse the
owner's MCP credential as an account token. No authenticated requests were made.

## Next required evidence

Identify the deployed service and its source/version, then inspect the routing
and authentication configuration without exporting secrets or databases.
The owner can run these read-only inventory commands in their VPS terminal:

```sh
docker ps --format 'table {{.Names}}\t{{.Image}}\t{{.Ports}}'
ss -ltnp
```

These commands do not print environment variables or token values. Do not send
`.env`, full `docker inspect`, private keys or Authorization header values.
Container names/images and listening ports help locate the correct service;
they do not independently prove its source revision.

After identifying Core, verify `/api/v1/me` using a dedicated test account and
the actual token issuance/expiry contract. Keep owner/admin credentials out of
the APK, source tree, provider settings and exported backups. Test credentials
must not grant production administrator privileges.

## Vertical acceptance for v0.4

1. Verified test session → real profile → account-specific local graph.
2. Guest → A → B → A preserves data and stops previous account workers.
3. Personal MCP memory rejects cross-account access on the server.
4. Administrator changes one global setting; a second client receives its new
   version without overwriting personal data. Server enforces admin role.
5. Session revocation and phone verification use confirmed server contracts.

Admin configuration is a planned capability, not an existing API. It needs
versioning, validation, rollback and a defined precedence over local settings.
Initial fields: default model, Cat instruction, enabled tools/features and
limits. User memory, conversations and BYOK secrets are not global settings.

This checkpoint does not enable login or claim v0.4 completion. No APK is needed
for this documentation-only change.

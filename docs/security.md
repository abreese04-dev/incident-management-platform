# Security

## Threat model (summary)

| Asset | Threat | Control |
|---|---|---|
| Accounts | Credential stuffing, brute force | BCrypt; nginx per-IP rate limit on login/register (30/min, burst 30); generic error messages; dummy hash comparison for unknown emails (equal timing) |
| Sessions | Token theft via XSS | Access token held **in memory only** (15 min TTL); refresh token in an `HttpOnly; SameSite=Strict; Path=/api/auth` cookie; strict CSP (`script-src 'self'`) |
| Sessions | Refresh token replay | Rotation on every use; reuse of a rotated token outside a 10s grace window revokes the whole token family |
| Incident data | IDOR or enumeration across requesters | Requesters' queries are pinned to `reporterId = self`; other people's incidents return **404** (not 403), so existence isn't revealed; internal notes filtered server-side |
| Privileged actions | Stale or forged role claims | Admin mutations re-check `active && role == ADMIN` against the DB (`ActorGuard`), not only the JWT claim |
| Data integrity | Lost updates, tampering | Optimistic locking (`@Version` + client version); audit rows written in the same transaction; DB trigger makes `audit_events` append-only |
| Real-time channel | Eavesdropping or forged events | STOMP CONNECT requires a valid JWT; SUBSCRIBE allow-list (`/topic/incidents` staff only); client SEND denied |
| Infrastructure | Exposed admin surfaces | Actuator on an internal management port (8081), not proxied; no SSH on AWS (SSM Session Manager); IMDSv2 only; secrets in SSM SecureString |
| Config | Running with a known secret | Startup **fails** with a missing, short or placeholder JWT secret outside `dev`/`test`/`demo` profiles |

## Review findings and fixes

A dedicated review pass (read-only, separate model) covered auth, authorization, transactions, queries, error handling, frontend token handling and config. Its findings and the fixes, each with a regression test:

| Severity | Finding | Fix |
|---|---|---|
| High | A deactivated or demoted admin, with a still-valid 15-min token, could PATCH themselves back to active or ADMIN | Self-changes of `role`/`active` rejected (422); admin actions re-verified against the DB (`ActorGuard`) |
| Medium | Two tabs refreshing at the same time: the loser was treated as token theft, logging the user out everywhere | Rotation records `revoked_reason`. Reusing a *rotated* token within 10s returns 401 without revoking the family (`V2__refresh_token_rotation.sql`) |
| Medium | Priority change or escalation after resolution could rewrite the SLA outcome (BREACHED → MET) | 422 for priority changes and escalation on RESOLVED/CLOSED incidents |
| Medium | A built-in fallback JWT secret was only warned about | Fail-fast `JwtSecretPolicy`; secrets supplied per profile; production reads it from SSM |
| Medium | Redis outage made `@Cacheable` throw, breaking incident creation | `ResilientCacheErrorHandler` logs (rate-limited) and falls through to the DB, including deferred after-commit cache writes |
| Medium | The "cache off" benchmark switch was silently ignored (custom `CacheManager`) | `CacheConfig` backs off when `spring.cache.type=none`; covered by a context test |
| Medium | Public demo: visitors could deactivate the demo accounts | Seeded accounts are immutable under the `demo` profile; SLA policy values bounded |
| Low | BCrypt limit is 72 **bytes**; 40 non-ASCII characters passed validation and caused a 500 | `@MaxUtf8Bytes(72)` → 400 |
| Low | First-response comment could fail with STALE_VERSION | Conditional bulk update (`... WHERE first_response_at IS NULL`), so no version bump |
| Low | Login held a DB connection during BCrypt | Hash comparison runs outside any transaction |

**Verified OK in the same review:**
- HS256 is pinned on encode and decode, so there's no algorithm confusion.
- Rotation is atomic under a row lock.
- LIKE escaping is correct, and the sort whitelist is enforced.
- There's no N+1 in list, comments or history.
- 500 responses are generic, and the request-id header is validated.
- The frontend has no `innerHTML`/`bypassSecurityTrust*` sinks and no open redirect via `returnUrl`.
- `open-in-view` is disabled.

## Accepted risks (documented tradeoffs)

- **Revocation latency:** deactivation or a role change takes effect for non-admin actions only when the current access token expires (≤ 15 min). Admin actions are re-checked immediately.
- **WebSocket token lifetime:** the JWT is checked at STOMP CONNECT. An open socket keeps receiving events after the token expires, until it reconnects (the client reconnects with a fresh token).
- **At-most-once push:** Redis pub/sub can drop a push if an instance crashes mid-delivery. Notifications are persisted, so clients recover on reload.
- **Fonts from Google:** Material icon fonts load from Google Fonts (allowed in the CSP). Self-hosting them would remove the third-party request.

# Interview guide: IT Incident & Support Management Platform (IMS)

A study guide for explaining and defending this project in full-stack interviews. Every claim below points at code you can open. Two rules hold throughout:

- **Only what is implemented is described as implemented.** Where a common interview topic is not in the code, it is marked **Not implemented** and answered as "what I would do next and why".
- **No performance numbers here.** For throughput and latency, say "see `docs/benchmarks.md`" (produced by `scripts/benchmark/run.sh`, which records the machine specs with every run).

Read alongside: `docs/architecture.md` (ADR table), `docs/api-contract.md`, `docs/lessons-learned.md`, `docs/security.md`.

---

## 1. Pitches

### 60-second pitch

"IMS is an IT incident and support desk. Requesters report incidents. Agents triage, assign, work and resolve them against per-priority SLAs. Admins manage users, SLA policies and an audit log. The backend is a Spring Boot 4.2 / Java 21 modular monolith on PostgreSQL 17, with Redis 7 for caching and for cross-instance pub/sub. The frontend is Angular 21 with signal-based stores, and live updates arrive over STOMP WebSockets. Locally and in CI it runs as **two API instances behind nginx**, so the multi-instance code paths are exercised all the time, not just in theory.

The three hardest problems were: first, **correctness under concurrency**, which I solved with optimistic locking on a client-supplied version, audit rows in the same transaction and events published only after commit; second, **secure sessions**, using in-memory access tokens and rotating refresh tokens with reuse detection plus a grace window for benign races; and third, **real-time delivery across instances**, with after-commit publishing to Redis, relaying to each instance's STOMP sessions and persisted notifications as the source of truth. CI runs unit tests, Testcontainers integration tests against real Postgres and Redis, and Playwright end-to-end tests against the Docker Compose stack, then publishes images. A Terraform and OIDC-based AWS deployment is written and validated but not live."

### 3-minute pitch

1. **Problem.** Support teams need one place where incidents are reported, routed, worked and measured against response and resolution deadlines, and where several agents can work the same queue at once without overwriting each other's changes.
2. **Users.** Three roles (`REQUESTER`, `AGENT`, `ADMIN`). Requesters see only their own incidents. Staff see everything. Admins also manage users, SLA policies and the global audit log (`docs/architecture.md`, Roles).
3. **Architecture.** A single deployable, packaged by feature under `com.ims.*` (`auth`, `incident`, `comment`, `sla`, `audit`, `notification`, `analytics`, `realtime`, `common`). nginx serves the SPA and proxies `/api` and `/ws` on the same origin. Postgres is the system of record. Flyway owns the schema. Redis caches two read-heavy things and carries real-time events between instances. A scheduled SLA scanner, guarded by a Postgres advisory lock, flags breaches.
4. **Hard problem 1: concurrency and integrity.** Every incident mutation carries the version the client saw. A mismatch is a visible `409 STALE_VERSION`, never a silent overwrite. Inside the same transaction the service writes an audit row (the table is append-only through a DB trigger) and notification rows, and publishes a domain event that only leaves the process after commit.
5. **Hard problem 2: sessions.** The access token is a 15-minute HS256 JWT held only in memory. The refresh token is opaque, stored as a SHA-256 hash, and sent in an `HttpOnly; SameSite=Strict; Path=/api/auth` cookie. It rotates on every use. Presenting a retired token revokes the whole token family, except within a 10-second grace window that exists only for tokens retired by normal rotation, because two tabs racing one refresh were logging real users out. Admin-only mutations re-check the caller in the database because the role claim can be up to 15 minutes old.
6. **Hard problem 3: real-time across instances.** After commit, events go to a Redis channel. Every instance, including the publisher, relays them to its own STOMP sessions. Redis pub/sub is at-most-once, so notifications are persisted and the bell reconciles from the database on load.
7. **Quality.** Unit tests for pure logic. Testcontainers ITs against real Postgres 17 and Redis 7 in one shared Spring context. Playwright E2E against the full compose stack. Every non-obvious bug is written down in `docs/lessons-learned.md`.
8. **Next.** A transactional outbox for at-least-once delivery, managed AWS services, tracing, and keyset pagination for deep lists (section 6).

---

## 2. Architecture walkthrough: "an agent assigns an incident"

```
Browser (Angular)                                 Instance api-1 (or api-2)
 incident-detail.ts run() ── POST /api/incidents/42/assign {version:3, assigneeId:7}
   errorInterceptor → authInterceptor (adds Bearer)
        │
        ▼
 [AWS only: Caddy TLS] → nginx  location ^~ /api/  → upstream ims_api (api-1, api-2)
        │
        ▼
 RequestIdFilter → Spring Security (BearerTokenAuthenticationFilter, NimbusJwtDecoder HS256)
        │
        ▼
 IncidentController#assign  (@Valid body, @PreAuthorize staff)
        │
        ▼
 IncidentService#assign  ── one @Transactional ────────────────────────────────┐
   requireVisible (404) → checkVersion (409) → validate assignee (422)          │
   saveAndFlush (UPDATE … WHERE version=?)                                     │
   AuditService.record (MANDATORY)                                             │
   publishEvent(IncidentDomainEvent ASSIGNED)                                  │
     └─ NotificationEventListener (@EventListener, same tx) → notification row  │
        └─ publishEvent(NotificationsCreated)                                  │
 COMMIT ───────────────────────────────────────────────────────────────────────┘
   AFTER_COMMIT: RealtimePublisher → Redis PUBLISH ims:events (2 envelopes)
                 MetricsEventListener
        │
        ▼
 Redis ── fan-out ──► RealtimeRelay on api-1 AND api-2
                        → /topic/incidents (staff sessions)
                        → /user/7/queue/notifications (assignee's sessions)
        │
        ▼
 Browser: RealtimeService Subjects → IncidentListStore (debounced reload),
          incident-detail (reload if event.version > shown version), NotificationStore (badge + toast)
```

Each hop, and why it exists:

1. **Angular component and stores.** `frontend/src/app/features/incidents/incident-detail.ts` `run()` sends the mutation with the `version` of the incident on screen. On `409 STALE_VERSION` it shows "Updated by someone else, reloaded" and re-fetches. *Why:* the client's version is how the server knows which state the user was looking at.
2. **Interceptors.** `core/http/auth.interceptor.ts` attaches `Authorization: Bearer` from the in-memory `AuthStore`. On a 401 it runs one shared refresh and retries once. `core/http/error.interceptor.ts` is registered outermost in `app.config.ts`, so it only toasts errors left over after the refresh and retry. *Why:* token plumbing and error UX live in one place instead of in every component.
3. **nginx** (`infra/nginx/default.conf`). It serves the SPA and proxies `/api/` and `/ws` to the `ims_api` upstream (two instances). It sets `Host $http_host`, `X-Forwarded-For` and `X-Request-Id $request_id`. *Why:* one origin means no CORS and allows a `SameSite=Strict` cookie (ADR 12). It also gives one place for security headers and the login rate limit, and load-balances across instances. On AWS, Caddy sits in front only for TLS (`infra/aws/docker-compose.prod.yml`).
4. **`RequestIdFilter`** (`common/web/RequestIdFilter.java`, `HIGHEST_PRECEDENCE`). It accepts a safe incoming `X-Request-Id` or generates one, puts it in the MDC and echoes it as a header. *Why:* it runs before Security, so even 401s carry an id that appears in the logs and in the problem body.
5. **Spring Security** (`auth/SecurityConfig.java`). The session policy is stateless, CSRF is off (explained in section 3.1), and the JWT is validated by `NimbusJwtDecoder` pinned to HS256 (`auth/JwtConfig.java`). The `role` claim becomes `ROLE_AGENT` through `JwtAuthenticationConverter`. *Why:* no session store, so any instance can serve any request.
6. **Controller** (`incident/IncidentController.java#assign`). `@Valid AssignRequest` (`version` is `@NotNull`) plus `@PreAuthorize("hasAnyRole('ADMIN','AGENT')")`. The controller stays thin: parse, authorize, delegate.
7. **Service transaction** (`incident/IncidentService.java#assign`):
   - `requireVisible` loads the incident with reporter and assignee in one query (`IncidentRepository#findWithPeopleById`, `@EntityGraph`). If the incident is missing, or not visible to the caller, the result is a 404.
   - `checkVersion` compares the client's version with the loaded one. A mismatch throws `ConflictException.staleVersion()` (409).
   - The assignee must exist, be active and be staff, otherwise `BusinessRuleException` (422). Assigning to the current assignee is a no-op.
   - `saveAndFlush` issues `UPDATE ... WHERE id=? AND version=?`. Hibernate's `@Version` catches a race between this transaction's read and its write. Flushing first also means the response and the event carry the *new* version (lessons-learned: "Call saveAndFlush before mapping to a DTO").
   - `AuditService.record` runs with `Propagation.MANDATORY`, so it cannot run outside the caller's transaction.
   - `events.publishEvent(IncidentDomainEvent.of(ASSIGNED, ...).withPreviousAssignee(previous))`.
8. **Notifications, in the same transaction.** `notification/NotificationEventListener.java` is a plain `@EventListener`, so it runs synchronously inside the transaction. `NotificationService#createFor` (`MANDATORY`) applies `NotificationRules` (never the actor, only active users, de-duplicated), loads recipients and actor in one `findAllById`, saves the rows and publishes `NotificationsCreated`. *Why:* notification rows commit or roll back together with the change that caused them.
9. **Commit, then AFTER_COMMIT.** `realtime/RealtimePublisher.java` uses `@TransactionalEventListener(phase = AFTER_COMMIT)` for both events and sends JSON `RealtimeEnvelope`s to the Redis channel `ims:events`. It catches every exception. `common/metrics/MetricsEventListener.java` also listens after commit. *Why:* a rolled-back change never produces a push or a metric. Note that this runs on the request thread after the commit and before the response is written, so Redis latency is added to the request. `spring.data.redis.timeout=2s` bounds it.
10. **Redis pub/sub fan-out.** `realtime/RedisRelayConfig.java` subscribes `RealtimeRelay` on every instance. The publisher also receives its own message, so there is **one delivery path** whether the client is connected to the publishing instance or to a peer.
11. **STOMP.** `RealtimeRelay#forward` calls `SimpMessagingTemplate.convertAndSend("/topic/incidents", ...)` or `convertAndSendToUser(userId, "/queue/notifications", ...)`. The in-memory simple broker (`realtime/WebSocketConfig.java`) delivers to sessions on this instance only. That is why Redis is needed.
12. **Angular store update.** `core/realtime/realtime.service.ts` exposes `incidentEvents$` and `notifications$`:
    - `features/incidents/incident-list.store.ts` debounces events for 500 ms and silently re-fetches the current page.
    - `incident-detail.ts` reloads only if `event.version > shownVersion`, so the agent who made the change does not reload their own update.
    - `features/notifications/notification.store.ts` prepends the notification (de-duplicated by id), increments the unread badge and shows a toast.

---

## 3. Deep dives

### 3.1 JWT access tokens and rotating refresh tokens

**How it works**
- **Access token.** Issued by `auth/AccessTokenService.java#issue`: HS256 JWT with claims `sub` (user id), `email`, `name`, `role`. TTL `ims.jwt.access-ttl: 15m`. It is validated statelessly on every request.
- **Signing secret.** `auth/JwtSecretPolicy.java#validate` refuses to start the app if the secret is missing, shorter than 32 bytes, or a known placeholder (`change-me`, `dev-only`, ...). Placeholders are allowed only with the `dev`, `test` or `demo` profile, or with `ims.jwt.allow-insecure-secret`, and then a large WARN banner is logged (ADR 17).
- **Refresh token.** `auth/RefreshTokenService.java`. It is 32 random bytes from `SecureRandom`, base64url-encoded. Only the SHA-256 hash is stored (`refresh_tokens.token_hash CHAR(64)`). TTL is 7 days.
  - **Families.** A login starts a family (`startFamily`). Each `rotate` retires the presented token with reason `ROTATED` and issues a successor in the same family.
  - **Reuse detection.** If the presented token is already revoked, the whole family is revoked with reason `REUSE` and the caller gets a 401.
  - **Grace window** (ADR 16, `V2__refresh_token_rotation.sql`). If the token was revoked with reason `ROTATED` less than `ims.auth.refresh-reuse-grace: 10s` ago, the caller gets a plain 401 and the family is kept. Tokens revoked by logout, reuse or deactivation never get grace.
  - **Serialization.** `RefreshTokenRepository#findByTokenHash` takes a `PESSIMISTIC_WRITE` row lock, so two concurrent refreshes serialize and the loser sees the winner's rotation.
  - **The revocation must commit.** `rotate` and `AuthService#refresh` use `@Transactional(noRollbackFor = ApiException.class)`. Without that, the family revocation would roll back together with the 401 (section 4, story 2).
- **Cookie** (`auth/AuthController.java#cookie`): `ims_refresh`, `HttpOnly`, `SameSite=Strict`, `Path=/api/auth`, `Secure` when `ims.auth.cookie-secure=true`. The refresh token is never in the JSON body.
- **In-memory access token** (`frontend/src/app/core/auth/auth.store.ts`). The token lives in a signal, never in `localStorage`. On startup `provideAppInitializer(() => inject(AuthStore).restore())` calls `/refresh` with the cookie.
- **Login.** `AuthService#login` always runs one BCrypt comparison (a dummy hash for unknown emails), so response timing does not reveal whether an email exists. It is deliberately **not** `@Transactional`, so a ~100 ms hash does not pin a DB connection (`AuthServiceTest` pins this).
- **`ActorGuard`** (`auth/ActorGuard.java#requireActiveAdmin`). Admin mutations (`UserService#create/update`, `SlaPolicyService#update`) re-load the caller and require `active && role == ADMIN` in the database. Self-changes of `role` or `active` are refused (422). Deactivation also revokes all refresh tokens (`RefreshTokenService#revokeAllForUser`).

**Why this design.** A stateless access token keeps every request free of a session lookup and lets instances scale horizontally. A short TTL limits how long a stolen access token is useful. Rotation plus reuse detection turns refresh-token theft into a detectable event: if the attacker and the real user both use the token, the second use kills the family. Keeping the access token in memory means it is not left in persistent storage. The DB re-check is spent only where a stale role claim is dangerous, which is the privileged writes.

**CSRF.** CSRF protection is disabled (comment in `SecurityConfig`). Every API call is authenticated by an `Authorization` header, which browsers never attach automatically. The only cookie-authenticated endpoints are `/api/auth/refresh` and `/logout`. The cookie is `SameSite=Strict` and scoped to `/api/auth`, so a cross-site page cannot make the browser send it.

**Alternatives considered**
- *Server sessions (Spring Session in Redis):* revocation is instant, but there is a store lookup on every request and Redis becomes a hard dependency.
- *Access token in `localStorage`:* survives reloads, but persists where any injected script can read it later.
- *A JWT denylist:* closes the 15-minute window, but needs a lookup per request. Rejected at this scale (ADR 2, ADR 15).
- *RS256 with a JWKS endpoint:* needed only if other services must verify tokens without holding the signing key.

**Tradeoffs and failure modes**
- **Revocation latency.** A deactivated or demoted user keeps ordinary (non-admin) access for up to 15 minutes.
- **The grace window has a blind spot.** An attacker who replays a stolen token within 10 s of a legitimate rotation is not detected on that attempt. A later replay still revokes the family.
- **The racing tab is not retried.** In a two-tab race, the losing tab gets a 401 and the client does not retry the refresh, so that tab falls back to the login page. The session survives, and a reload works.
- **In-memory storage does not defeat XSS.** Script running on the page can call the API while the page is open. It can even `POST /api/auth/refresh`, because the browser attaches the cookie for a same-origin request, and read the new access token from the response. HttpOnly only stops the refresh token itself from being exfiltrated. The real XSS defenses are the strict CSP (`script-src 'self'`) and Angular's template escaping. `docs/security.md` records no `innerHTML` or `bypassSecurityTrust*` sinks.
- **The WebSocket is authenticated only at CONNECT.** A socket can outlive its token until it reconnects.
- **Not implemented:** binding refresh tokens to a device or fingerprint, a "my sessions" list, signing-key rotation (no `kid`), and cleanup of expired `refresh_tokens` rows.

**At 10x / 100x.** The refresh table grows by one row per refresh. I would add a scheduled purge of expired families and an index on `expires_at`. For several services, I would move to asymmetric keys (RS256 or EdDSA) with a JWKS endpoint and `kid`-based rotation. For instant revocation at scale, I would use a small Redis denylist of `jti`s that expires after the access TTL, or a per-user "tokens valid after" timestamp checked against `iat`. If enterprise SSO arrives, I would delegate identity to an OIDC provider and keep the app as a resource server, which `spring-boot-starter-oauth2-resource-server` already makes natural.

### 3.2 RBAC and IDOR prevention: why 404, not 403

**How it works**
- **Coarse checks.** Role gates use `@PreAuthorize` on controllers (staff-only incident endpoints, `/history`, analytics, admin endpoints).
- **Visibility.** Rules live in the service. `IncidentService#requireVisible` throws `NotFoundException` when a non-staff caller is not the reporter. Comments, the comment list and transitions all go through it.
- **List queries.** `IncidentService#list` pins `reporterId = actor.id()` for requesters, whatever they ask for. `IncidentSpecifications` deliberately "knows nothing about security".
- **Internal notes.** They are filtered in the query (`CommentService#list`). A requester posting one gets 403.
- **Notifications.** `findByIdAndUserId`, so another user's notification id is a 404.
- **Tests.** `RbacIT` checks every incident endpoint ("requesterGetsNotFoundForSomeoneElsesIncidentOnEveryIncidentEndpoint", "notFoundForAnotherUsersIncidentIsIndistinguishableFromAMissingOne"). `e2e/tests/rbac.spec.ts` covers the UI.

**Why 404.** A 403 for "exists but not yours" against a 404 for "doesn't exist" lets a requester enumerate incident ids and learn how many incidents exist. Answering 404 for both reveals nothing. 403 is still correct where the *capability* is not secret: a requester calling a staff-only endpoint gets 403, because "requesters cannot assign" leaks no data.

**Alternatives.** Random UUIDs or opaque keys instead of sequential ids reduce guessability but are not authorization. You still need the ownership check, and sequential `INC-42` keys are what support desks expect. Row-level security in Postgres is a stronger second layer (see the multi-tenancy question in section 5).

**Subtlety worth knowing.** Spring validates a `@Valid @RequestBody` during argument resolution, which happens *before* the `@PreAuthorize` proxy runs. So a requester posting a malformed assign body gets 400, not 403. That leaks nothing, but `AnalyticsController#summary` deliberately validates `days` by hand so that a requester always gets 403 first.

**At scale.** As rules grow (teams, queues, tenants), move from "role + reporter" checks to a policy layer, for example a `Specification` contributed by an authorization service, or Postgres RLS keyed on a session variable. Keep the 404 rule.

### 3.3 Optimistic locking with a client version, and the conditional first-response update

**How it works.** There are two layers, and both map to `409 STALE_VERSION`:
1. **Explicit client version** (`IncidentService#checkVersion`). The request body carries the version the user saw. This catches the *think-time* race: the user loaded v3, someone else saved v4, and the user's form still says v3. Hibernate alone cannot catch this, because the server's own read and write would both see v4.
2. **`@Version` on `Incident`.** This catches the race between this transaction's read and its write (`UPDATE ... WHERE version = ?`). `GlobalExceptionHandler#handleOptimisticLock` maps `OptimisticLockingFailureException` to the same 409.

**First response** (ADR 19). `firstResponseAt` is set the first time a staff member other than the reporter posts a public comment (or moves the incident to IN_PROGRESS).
- **By a comment** (`CommentService#create`): `IncidentRepository#markFirstResponse`, a JPQL bulk `update ... where id=:id and firstResponseAt is null`.
  - The bulk update bypasses `@Version`, so posting a comment can never fail with STALE_VERSION just because someone edited the title meanwhile.
  - The `is null` condition makes it a compare-and-set: only one caller gets an update count of 1.
  - `@Modifying(flushAutomatically = true)` flushes pending changes first, and `entityManager.refresh(incident)` afterwards stops the stale in-memory `null` from being written back.
- **By a status transition:** set on the entity, and the version is bumped as usual.

**Why.** Agents often work the same ticket at once. A lost update must be visible, not silent (ADR 4). Pessimistic locks held across user think time would block other agents and leak locks when browsers close.

**Alternatives.** `ETag` / `If-Match` headers carrying the version are the more HTTP-idiomatic form of the same idea. A body field is simpler for JSON clients and is explicit in the contract. Last-write-wins was rejected. Field-level merging (only conflict when the same field changed) is friendlier but needs per-field versions or diffing.

**Failure modes.** Under heavy contention on one hot incident, users see more 409s. The UI handles this by reloading (`incident-detail.ts#run`), and `e2e/tests/concurrency.spec.ts` proves it. The first-response tradeoff: other clients keep a valid version although `firstResponseAt` changed. They see it on the next load or push.

**At scale.** Optimistic locking scales well because it holds no locks. If one entity becomes a hotspot, split the hot fields (for example counters) into separate rows, or add server-side retry for commutative operations.

### 3.4 The status machine

**How it works.** `incident/StatusTransitions.java` is an `EnumMap<Status, Set<Status>>`:
- `OPEN -> IN_PROGRESS | CLOSED`
- `IN_PROGRESS -> ON_HOLD | RESOLVED`
- `ON_HOLD -> IN_PROGRESS`
- `RESOLVED -> CLOSED | IN_PROGRESS`
- `CLOSED` is terminal.

`isReporterMove` allows only RESOLVED → CLOSED (confirm) or RESOLVED → IN_PROGRESS (reopen) for the reporter.

`IncidentService#transition` checks, in this order: permission (403), version (409 STALE_VERSION), legality (409 `INVALID_TRANSITION`), and that RESOLVED has a non-blank note (400). Then it applies the side effects:
- reopening clears `resolvedAt` and `resolutionNote`;
- RESOLVED sets `resolvedAt`;
- CLOSED sets `closedAt`;
- a first pick-up sets `firstResponseAt`.

After resolution, priority changes and escalation are refused with 422 (`requireSlaStillRunning`), so a breach cannot be erased after the fact (`docs/security.md`, a Medium finding).

**Why.** The rules are visible in one place, `StatusTransitionsTest` covers them, and invalid moves are 409s (ADR 5). The frontend copy in `features/incidents/status-machine.ts` only decides which buttons to show. The server is the authority.

**Alternatives.** A configurable workflow engine (Spring Statemachine, a BPMN engine) or table-driven workflows per tenant. That is overkill for one fixed workflow.

**At scale.** If customers need custom workflows, store transitions per tenant or category in a table, cache them, and keep the same `isAllowed(from, to)` interface.

### 3.5 Transactional audit log and the append-only trigger

**How it works**
- `audit/AuditService.java#record` uses `Propagation.MANDATORY`. Calling it without a transaction throws, so an audit row can never be missing after a commit or survive a rollback.
- `AuditEvent` is a Hibernate `@Immutable` entity. `details` is `JSONB` holding the diff, for example `{"from":"OPEN","to":"IN_PROGRESS"}` or `{"changes":{"priority":["P3","P2"]}}`.
- `actor_id` is NULL for system actions (the SLA scanner).
- In `V1__init.sql`, the trigger `audit_events_append_only` (`BEFORE UPDATE OR DELETE ... FOR EACH ROW`) raises an exception.
- Indexes serve the per-entity history (`ix_audit_entity`), the global newest-first list and per-actor filtering.

**Why.** If the audit is written in the same transaction as the change, it cannot drift from the data. The trigger means even a bug or a careless SQL session through the app's DB user cannot edit history (ADR 6).

**Alternatives.** CDC (Debezium) into an audit store, or the outbox pattern. Both are more moving parts. Hibernate Envers records entity versions, but not business-level actions such as "escalated with reason X".

**Failure modes and honest limits**
- The trigger does not cover `TRUNCATE` (that needs a statement-level trigger, or revoking the privilege).
- The table owner can `DROP TRIGGER`.
- In this project the app connects as the schema owner.

Real tamper resistance would need a separate migration role, an app role with only `INSERT`/`SELECT` on `audit_events`, and ideally hash-chaining rows or shipping them to write-once storage. **Not implemented.**

**At scale.** Partition `audit_events` by month (it is append-only, so old partitions can be detached and archived) and keep the hot indexes on recent partitions.

### 3.6 After-commit events and Redis fan-out

**How it works.** The listener phases are split deliberately (`incident/event/IncidentDomainEvent.java` javadoc):
- **Synchronous `@EventListener`**, for writes that must share the transaction: notifications.
- **`@TransactionalEventListener(AFTER_COMMIT)`**, for side effects that must only see committed data: the Redis publish and the metrics.

`RealtimePublisher` catches everything, because an exception in an after-commit callback would reach the caller of `commit()` even though the data is committed (lessons-learned). `RealtimeRelay` drops malformed messages without killing the subscription.

`RealtimeIT` proves several properties:
- nothing is published on a stale-version failure;
- nothing is published when the transaction rolls back after the event was published (`RollbackProbe`);
- envelopes from "another instance" reach local sessions;
- notification envelopes reach only their target user.

**Delivery semantics: at-most-once.** A push can be lost in three ways:
- the instance crashes between commit and publish;
- Redis is unreachable (the publish is skipped and logged);
- a subscriber instance is disconnected from Redis at that moment, because pub/sub has no persistence or replay.

**Why notifications are persisted.** The database row is the truth and the push is only an optimization. The bell loads the unread count from `GET /api/notifications/unread-count` when the user signs in or reloads (`NotificationStore`). Incident views are re-fetched over REST when an event arrives, so the event payload is only a hint.

**Why Redis pub/sub and not a full broker.** Redis is already there for the cache. Pub/sub gives multi-instance fan-out with no new infrastructure (ADR 7). The alternative is Spring's STOMP broker relay to RabbitMQ or ActiveMQ, which moves session and subscription state into the broker. That is more robust but is another stateful service to run.

**Upgrade path to at-least-once.**
1. **Transactional outbox.** Write an `outbox` row in the same transaction as the change.
2. **Relay.** A relay (a polling publisher with `FOR UPDATE SKIP LOCKED`, or Debezium CDC) publishes to Kafka or Redis Streams and marks rows as sent.
3. **Consumers.** Each instance consumes with its own consumer group and offsets, and catches up after a disconnect.
4. **Client reconciliation.** On STOMP reconnect, the client re-fetches the unread count and the current view.

**The client is already idempotent:** `NotificationStore#onPush` de-duplicates by notification id, and `incident-detail.ts` ignores events whose `version` is not newer. So duplicates from at-least-once delivery would be harmless, and the upgrade is mostly server-side.

**At 10x / 100x.**
- Move the publish off the request thread (the outbox does this).
- The simple broker keeps every session in memory per instance, which is fine to many thousands of sessions per instance. Beyond that, use a broker relay or a dedicated real-time tier.
- A single global `/topic/incidents` becomes noisy. Switch to per-queue or per-team topics so clients receive only what they display.

### 3.7 The SLA scanner and its advisory lock

**How it works**
- `sla/SlaScanScheduler.java#tick` runs `@Scheduled(fixedDelayString = "${ims.sla.scan-interval:60s}")` on its own single-thread `taskScheduler` bean. That bean is needed because the WebSocket support registers `messageBrokerTaskScheduler`, which would otherwise make Boot's scheduler back off (lessons-learned).
- `sla/SlaScanner.java#scan` is a single `@Transactional` that:
  1. Calls `pg_try_advisory_xact_lock(0x494D53534C41)` ("IMSSLA"). If another instance holds the lock, it returns 0 immediately. No waiting, no queueing.
  2. Loads up to `BATCH_SIZE = 200` candidates (`IncidentRepository#findSlaBreachCandidates`: active, `sla_breached = false`, resolution overdue or (no first response and response overdue), oldest deadline first).
  3. Re-checks each one in memory (`SlaBreach#classify`; a missed resolution deadline wins over a missed response deadline).
  4. For each breach: `markSlaBreached` (sets the flag and bumps `escalationLevel`; priority and due dates are unchanged), `saveAndFlush`, an audit row with `actor_id NULL` and `details {breach, dueAt}`, and an `SLA_BREACHED` domain event. The event notifies the assignee and all active admins, and is pushed after commit.
- The scanner uses the injected `Clock`, not the database's `now()`, so tests are deterministic.

**On lock contention.** The losing instance logs at DEBUG and does nothing this tick. The lock is transaction-scoped, so it is released at commit or rollback, and a crashed scanner can never leave it held. `SlaScannerIT#whileAnotherSessionHoldsTheAdvisoryLockTheScanDoesNothing` holds a session lock on another connection to prove this.

**On optimistic-lock conflicts.** If an agent edits a candidate between the scanner's read and its flush, Hibernate throws and the *whole* scan transaction rolls back: audit rows, notifications and events. `tick` catches `OptimisticLockingFailureException` and logs at INFO. This is safe because nothing was committed, the candidate predicate is still true, and the next tick retries. The `SlaScanner` javadoc explains why I did not retry inside the transaction or use a savepoint per row.

**Why.** Exactly one scanner per tick across N instances, with no new dependency such as ShedLock or Quartz (ADR 10).

**Alternatives.**
- *ShedLock:* a lock table, works on many databases.
- *Quartz clustered:* heavyweight.
- *A dedicated worker:* the cleanest at scale.
- *`SELECT ... FOR UPDATE SKIP LOCKED`:* lets several instances share the work instead of electing one.
- *A per-incident delayed job:* exact deadlines instead of polling.

**Tradeoffs and failure modes**
- Detection granularity is the interval: a breach is flagged up to roughly 60 s plus the scan duration late.
- The throughput cap is 200 flags per tick. A backlog drains over several ticks, most overdue first.
- **Starvation risk:** because the order is oldest-deadline-first and one conflict rolls back the batch, an incident edited continuously could keep the whole batch from committing. It is rare and self-healing once edits stop, but it is real.
- The partial index `ix_incidents_sla_scan` is on `resolution_due_at` for active, unbreached rows. It keeps the candidate set small, but the response-deadline branch of the `OR` cannot use it as a range.

**At 10x / 100x.**
- Commit per incident or per small chunk (each with its own transaction), so one conflict costs one row.
- Loop until there are no candidates instead of one batch per tick.
- Use `FOR UPDATE SKIP LOCKED` so instances share the load.
- Consider exact-time scheduling (a delay queue keyed by due time) so breaches fire on time instead of on the next poll.

### 3.8 Caching

**What is cached**
- `slaPolicies`: `SlaPolicyService#findAll`, read on every incident create or priority change. TTL `10m`. Evicted with `@CacheEvict(allEntries = true)` on update.
- `analytics`: `AnalyticsService#summary`, keyed by `days`. TTL `30s`, and **never evicted on write** (ADR 8).
- Default TTL is `10m` (`ims.cache` in `application.yml`). Keys are prefixed `ims:`, and null values are not cached.

**TTL vs evict-on-write.**
- *Analytics* consists of aggregations over the whole table, which are the most expensive reads. Under write load, evict-on-write would empty the cache constantly. A dashboard that is up to 30 s stale is acceptable, and the incident views are real-time anyway.
- *SLA policies* change rarely, and an admin expects to see the change at once, so they are evicted on write.

**Transaction-aware and commit-aware** (`common/config/CacheConfig.java`, `CommitAwareCache.java`)
- `manager.setTransactionAware(true)` defers puts and evictions until the DB transaction commits. Otherwise a concurrent reader could re-cache old data between the evict and the commit, or a rolled-back write could evict for nothing.
- **The Lettuce discovery** (section 4, story 1). On Lettuce, `RedisCache.put/evict/clear` are fire-and-forget. The command is sent asynchronously and the call returns before Redis has executed it. So the HTTP response could leave before the `DEL` landed. `CommitAwareCache` keeps the after-commit timing but calls the blocking variants: `putIfAbsent`, `evictIfPresent` and `invalidate`. `CacheConfig#decorateCache` installs it. `CommitAwareCacheTest` pins the behavior.

**Error handling** (`ResilientCacheErrorHandler`, ADR 18). Every cache error falls through to the database, with at most one WARN per minute plus a suppressed-error count. Deferred after-commit write failures are routed to the same handler, because the cache aspect never sees them (`CacheOutageTest` simulates Redis refusing connections without Docker). Before this, a Redis outage turned incident creation into a 500.

**Serialization safety.** `GenericJacksonJsonRedisSerializer` with default typing restricted to `com.ims.`, `java.util.` and `java.time.`, so content in Redis cannot instantiate arbitrary classes. The service caches `ArrayList` because JDK immutable lists do not round-trip.

**Switch-off.** `spring.cache.type=none` makes the Redis manager back off (`@ConditionalOnProperty`), so benchmarks can compare cache on and off. `CacheConfigTest` covers this.

**Stampede considerations.** When the analytics entry expires, concurrent requests all miss and each runs the four aggregation queries. `@Cacheable(sync = true)` is **not** used. It would only serialize within one instance anyway, because `nonLockingRedisCacheWriter` is configured. What I would do if it mattered:
- `sync = true` to collapse misses per instance;
- or a scheduled refresher that recomputes the summary every N seconds, so readers never compute;
- or probabilistic early expiration.

**Failure modes.** During an outage the cache is bypassed (more DB load). A failed eviction leaves a stale `slaPolicies` entry until its TTL (at most 10 min). Redis runs with `allkeys-lru` and no persistence in compose, which is right for a cache, and pub/sub does not depend on stored keys.

**At 10x / 100x.** Precompute analytics into rollup tables (daily counts per status, priority and category), maintained incrementally or by a job, and cache the rollups. Add a small in-process cache (Caffeine) in front of Redis for `slaPolicies`, invalidated through the existing pub/sub channel.

### 3.9 Search: pg_trgm, LIKE escaping and indexes

**How it works**
- `IncidentSpecifications#matching` builds `lower(title) LIKE :p ESCAPE '\' OR lower(description) LIKE :p ESCAPE '\'`.
- `common/web/SearchPatterns.java#contains` lower-cases the input and escapes `%`, `_` and `\`, so user input is never treated as a pattern (`IncidentSearchIT#likeMetacharactersInTheQueryAreLiteral`).
- `V1__init.sql` creates `pg_trgm` and GIN indexes on **`lower(title)`** and **`lower(description)`** with `gin_trgm_ops`.
  - The index expression must match the query expression exactly. An index on plain `title` is ignored (lessons-learned).

**Other indexes, chosen per query**
- `ix_incidents_status_created (status, created_at DESC)` for the default list.
- `ix_incidents_created`.
- `ix_incidents_assignee_status` for "my queue".
- `ix_incidents_reporter_created` for a requester's own list.
- The **partial** `ix_incidents_sla_scan ON (resolution_due_at) WHERE status IN (active) AND sla_breached = FALSE`, which indexes only the rows the scanner can care about, so it stays small as resolved history grows.
- On notifications, a partial `ix_notifications_user_unread ... WHERE read_at IS NULL` for the badge count.

**Why.** Substring search with no extra infrastructure (ADR 9). Query plans are captured by `scripts/benchmark/search-explain.sql` (results under `scripts/benchmark/results/`, discussed in `docs/benchmarks.md`).

**Alternatives.**
- *Postgres full-text search (`tsvector`):* stemming and ranking, but no arbitrary substrings.
- *Elasticsearch or OpenSearch:* relevance ranking, facets and typo tolerance, at the cost of another cluster and sync pipeline.

**Tradeoffs.** Results are not relevance-ranked. GIN trigram indexes on a large `description` cost write throughput and disk. Trigram indexes help little for very short terms (under three characters).

**At 10x / 100x.** Combine search with selective filters, cap search to recent windows by default, or move to a search engine fed from the outbox.

### 3.10 Pagination, the sort whitelist and N+1 prevention

**How it works**
- Spring `Pageable` defaults are `default-page-size: 20` and `max-page-size: 100` (`application.yml`).
- `common/web/SortSupport.java#validated` rejects any sort property outside `IncidentService.SORTABLE` (`createdAt, updatedAt, priority, status, resolutionDueAt`) with 400. It applies the default `createdAt,desc` and appends `id` as a tie-breaker, so pages never overlap or skip rows when timestamps tie (`IncidentSearchIT#paginatesWithoutGapsOrOverlapsAndReportsTotals`).
- Responses use `PageResponse` (a stable contract shape) instead of serializing Spring's `Page`.
- **N+1.** `IncidentRepository#findAll(spec, pageable)` and `#findWithPeopleById` are `@EntityGraph(attributePaths = {"reporter", "assignee"})`. These are to-one joins, so pagination stays in SQL. `IncidentSearchIT#listingDoesNotIssueOneQueryPerRow` enables Hibernate statistics and asserts at most 2 statements (the page query and the count) for 6 rows with distinct reporters and assignees. `NotificationService#createFor` loads recipients and actor in one `findAllById`. `open-in-view` is false, so lazy loading cannot sneak into view rendering.

**Why the whitelist.** Sorting by arbitrary properties can reach fields without indexes (an easy denial of service) or internal fields. A 400 is also clearer than silently ignoring the parameter.

**Tradeoffs.** Offset pagination costs O(offset) and needs a `count(*)` per page. Both grow with table size.

**At 10x / 100x.** Use keyset (seek) pagination on `(created_at, id)` for infinite scroll, use estimated counts (or "more than 1,000"), and cover common filter and sort combinations with composite indexes.

### 3.11 Error model (RFC 9457) and request-id correlation

**How it works**
- `common/error/Problems.java#body` builds `{type: "about:blank", title, status, detail, instance, code, errors[], requestId}` as `application/problem+json`. It uses a plain map because Spring's `ProblemDetail` omits the default `type` (lessons-learned).
- `GlobalExceptionHandler`:
  - maps `ApiException` subclasses (each with a stable `code`);
  - maps `OptimisticLockingFailureException` to 409 `STALE_VERSION`;
  - maps bean validation to 400 `VALIDATION_FAILED` with field errors;
  - maps malformed JSON or type mismatches to 400 `BAD_REQUEST`;
  - has explicit `AccessDeniedException` and `AuthenticationException` handlers, because otherwise the catch-all would turn `@PreAuthorize` denials into 500s;
  - ends with a catch-all 500 `INTERNAL_ERROR` whose message tells the user to quote the request id, with no stack trace.
- Errors raised inside the Security filter chain never reach MVC, so `auth/ProblemSecurityHandlers.java` writes the same body by hand.
- **Correlation.**
  - nginx sets `X-Request-Id $request_id` on every proxied API request.
  - `RequestIdFilter` accepts it only if it matches `[A-Za-z0-9._-]{1,64}`, which prevents log and header injection, and otherwise generates a UUID.
  - The id goes into the MDC, the response header, the problem body and every log line (`logging.pattern.level: "%5p [%X{requestId:-}]"`, or the ECS JSON output in compose).
- **Frontend.** `core/http/problem.ts` reads `code` and `detail`. The error interceptor stays silent for 401, `VALIDATION_FAILED` (forms render the field errors) and `STALE_VERSION` (the detail page handles it).

**Why.** One shape for every error, so clients branch on `code`, not on English text. The request id lets a user's screenshot be matched to a log line.

**Alternatives.** Ad-hoc `{error: "..."}` bodies, or GraphQL-style error arrays. RFC 9457 is the standard for HTTP APIs and is supported natively by Spring.

### 3.12 Observability

**How it works**
- Actuator runs on the **management port 8081** (`management.server.port`), which nginx never routes (ADR 13). It exposes `health` (with liveness and readiness probes), `info`, `metrics` and `prometheus`.
- **Custom metrics** (`common/metrics/ImsMetrics.java`), registered eagerly so they read 0 from the first scrape:
  - `ims.incidents.reported{priority}`. It is not called `...created` because Prometheus reserves the `_created` suffix (lessons-learned).
  - `ims.incidents.resolved{priority}`
  - the `ims.incidents.resolution.time{priority}` timer
  - `ims.sla.breaches{priority}`
  - `ims.auth.login{outcome}`
  - the `ims.websocket.sessions` gauge, backed by a set of session ids so duplicate disconnect events cannot make it drift.
- Incident metrics are recorded `AFTER_COMMIT` (`MetricsEventListener`), so rolled-back changes are never counted.
- Common tags are `application` and `instance` (`IMS_INSTANCE_ID`). `http.server.requests` publishes histogram buckets.
- `infra/observability/prometheus.yml` scrapes `api-1:8081` and `api-2:8081`. The provisioned Grafana dashboard (`infra/observability/grafana/dashboards/ims-overview.json`) has panels for request rate, p95 latency, 5xx rate, incidents per hour, SLA breaches, WebSocket sessions per instance, JVM heap, DB pool active and pending connections, and cache hit and miss.
- **Structured logs.** Compose sets `LOGGING_STRUCTURED_FORMAT_CONSOLE: ecs` (Spring Boot's built-in ECS JSON), which includes the MDC request id. The default profile logs plain text with the request id. Production compose limits log files to 10 MB × 3.

**Not implemented:**
- Distributed tracing (no Micrometer Tracing or OpenTelemetry).
- Alerting rules.
- Prometheus and Grafana in the AWS stack: they are a local `observability` compose profile only.
- Log shipping.

**Next.** Add `micrometer-tracing-bridge-otel` plus an OTLP exporter so trace ids join the request id in logs. Add alerts on 5xx rate, p95 latency, pool pending connections and the SLA breach rate. Ship ECS logs to a central store (CloudWatch, Loki or Elastic).

### 3.13 Angular: signal stores, interceptors, zoneless, URL-synced filters, real-time

**Signal stores, not NgRx** (ADR 11).
- `AuthStore`, `NotificationStore` (root) and `IncidentListStore` (provided by the component, so its subscriptions die with the page) are `@Injectable` classes with private writable signals, public read-only signals and `computed` views.
- RxJS is kept where it is the better tool: `switchMap` cancels outdated list requests, and `debounceTime(500)` coalesces bursts of real-time events.
- *Why:* less boilerplate, native Angular reactivity, and enough for this app's state size.
- *Cost:* no Redux DevTools time travel and no enforced action log.
- *When NgRx would win:* large teams, complex cross-feature state, and a need for strict event-sourced UI state.

**Single-flight refresh** (`AuthStore#refresh`). The in-flight observable is cached with `shareReplay({bufferSize: 1, refCount: false})` and cleared in `finalize`, so ten concurrent 401s share one `POST /api/auth/refresh` and the next burst starts a fresh one. The interceptor skips `/api/auth/{login,register,refresh,logout}`, otherwise a failed refresh would try to refresh itself forever. Interceptor order matters: `withInterceptors([errorInterceptor, authInterceptor])`, and the first one listed is the outermost (lessons-learned).

**Zoneless.** `zone.js` is not a dependency and there are no polyfills in `angular.json`; Angular 21 runs zoneless by default. Change detection is driven by signals and events, and components use `OnPush`. A test consequence: zoneless tests need `detectChanges()` after router navigation before an `effect()` that reads route params runs (lessons-learned).

**URL-synced filters** (`features/incidents/incident-filters.ts`).
- `filtersFromParams` validates every query parameter and falls back to defaults (sort is whitelisted on the client too). `filtersToParams` omits defaults so URLs stay canonical.
- `incident-list.ts` derives `filters` as a `computed` from `toSignal(route.queryParams)` and navigates to change them.
- Result: filters survive reloads, can be shared and bookmarked, and work with the back button (`e2e/tests/incident-lifecycle.spec.ts`, "the filter survives a reload").

**Real-time reconnect** (`core/realtime/realtime.service.ts`).
- An `effect` on `auth.userId()` connects on login and disconnects on logout.
- `beforeConnect` is async and calls `AuthStore#ensureFreshToken()`, which refreshes if the token is within 30 s of expiry. The CONNECT header is only checked at connect time, and the 15-minute token will have expired by the time a long-lived socket reconnects.
- stompjs has a fixed `reconnectDelay`, so exponential backoff (1 s, 2 s, 4 s ... capped at 30 s) is done by changing `client.reconnectDelay` in `onWebSocketClose`. Heartbeats are 10 s each way, matching the server.

**Gap.** On reconnect, the client does not re-fetch the unread count or the current list. The docs say it should (section 6).

### 3.14 Testing strategy

**Layers**
- **Unit (`*Test`, Surefire)** covers pure logic, with Mockito and no Spring context where possible: `StatusTransitionsTest`, `SlaCalculatorTest`, `SlaBreachTest`, `NotificationRulesTest`, `SearchPatternsTest`, `SortSupportTest`, `JwtSecretPolicyTest`, `CommitAwareCacheTest`, `ResilientCacheErrorHandlerTest`. Some tests pin *annotations*: `RefreshTokenServiceTest` asserts `noRollbackFor` contains `ApiException`, and `AuthServiceTest` asserts `login` is not `@Transactional`. These are regressions that behavior tests would miss.
- **Integration (`*IT`, Failsafe in `mvn verify`)** runs against real Postgres 17 and Redis 7 through Testcontainers `@ServiceConnection` (`TestcontainersConfiguration.java`), with MockMvc and a real server port.
- **E2E (Playwright)** runs against the full compose stack: nginx, two API instances, Postgres and Redis (`e2e/tests/*.spec.ts`).

**Why real Postgres instead of H2.** The code depends on Postgres-specific behavior that H2 cannot reproduce:
- `pg_trgm` and GIN expression indexes;
- `pg_try_advisory_xact_lock`;
- the PL/pgSQL append-only trigger;
- `JSONB`;
- `TIMESTAMPTZ` precision (the app `Clock` is truncated to milliseconds so values round-trip, `ClockConfig`);
- `FILTER` clauses and `generate_series` in analytics;
- `ddl-auto=validate` against the real Flyway schema.

Passing on H2 would prove nothing about production.

**Shared-context base class** (`support/AbstractIntegrationTest.java`).
- One `@SpringBootTest(RANDOM_PORT)` context and one container pair for all ITs, which keeps the suite fast.
- Tests isolate themselves by creating unique users and incidents (`uid()`) instead of truncating tables, and they never assume an empty DB (lessons-learned).
- It sets `ims.sla.scanner-enabled=false` so a background scan never races assertions.
- `@RecordApplicationEvents` lets tests assert on domain events.

**Deterministic time.**
- Everything reads an injected `Clock`. Unit tests use `Fixtures.clockAt(...)` (`Clock.fixed`).
- ITs move data rather than time. `SlaScannerIT#setDeadlines` shifts due dates relative to now. `AuthIT` moves `revoked_at` back in the database to leave the grace window instead of sleeping.
- `SlaScanner` uses the app `Clock`, not the DB's `now()`, for the same reason.

**WebSocket ITs** (`realtime/RealtimeIT.java`, `support/StompTestClient.java`). They connect a real STOMP client to the random port and cover:
- rejected CONNECTs (missing, bad or expired tokens);
- the subscription allow-list;
- SEND denied;
- events after commit and none after rollback;
- relay envelopes from "another instance";
- the session gauge.

The simple broker gives no RECEIPT for SUBSCRIBE and processes it asynchronously. So `StompTestClient.subscribe` publishes probe messages until one arrives, and only then do the real assertions begin. Everything waits on `BlockingQueue.poll(timeout)`, never on sleeps.

**E2E determinism**
- **Stale-version test.** `e2e/tests/concurrency.spec.ts` stubs agent B's socket with `page.routeWebSocket('**/ws', () => {})`. The socket opens but STOMP CONNECT is never answered, so B's page cannot receive a push and stays stale. The 409 path is then deterministic, with or without the real-time backend.
- **Login once per role.** `auth.setup.ts` logs in once per role, because a rotating refresh cookie restores a session exactly once and per-test logins would hit nginx's 30/min login limit.
- **CSP smoke test.** `smoke.spec.ts` asserts computed styles and no CSP violations, which is a class of bug unit tests cannot see.

**Coverage.** JaCoCo reports are uploaded by CI. Quote the CI summary or the report, never a remembered number.

### 3.15 CI/CD and the AWS design

**CI** (`.github/workflows/ci.yml`)
1. **backend:** `./mvnw -B verify` (unit and Testcontainers ITs) plus a test summary and report artifacts.
2. **frontend:** `npm ci`, Vitest, production build.
3. **e2e:** needs both. Runs `docker compose up --build --wait`, then Playwright (one retry in CI), and dumps compose logs on failure.
4. **images:** only on a push to `main` after E2E. Builds and pushes backend and frontend images to GHCR tagged with the commit SHA and `latest`, with BuildKit cache.

`concurrency` cancels superseded runs, and permissions default to `contents: read`.

**CD** (`.github/workflows/deploy.yml`)
- **Trigger and gates.** Triggered by a successful CI `workflow_run` on `main`, or by a manual dispatch with a SHA. It is inert unless `vars.AWS_DEPLOY_ENABLED == 'true'`. The job binds to the `production` environment, where approval rules can live.
- **OIDC.** `aws-actions/configure-aws-credentials` assumes a role through GitHub's OIDC token. **No long-lived AWS keys are stored in GitHub.** The trust policy (`infra/aws/terraform/iam.tf`) requires `aud = sts.amazonaws.com` and `sub = repo:<owner/repo>:environment:production`.
- **SSM, no SSH.** The deploy role may only `ssm:SendCommand` the stock `AWS-RunShellScript` document on *that one instance* and read the result. The security group allows only 80 and 443 (`network.tf`). Shell access is through SSM Session Manager.
- **Deploy script** (`infra/aws/deploy.sh`, run on the host).
  - It validates the SHA format, fetches the compose file for that commit, and reads secrets from SSM Parameter Store (`SecureString`, generated by Terraform's `random_password` in `secrets.tf`) into a `umask 077` `.env`.
  - Then it pulls the SHA-pinned images, runs `docker compose up -d --wait` and prunes old images.
  - The workflow then smoke-tests `/` and `/v3/api-docs`, and asserts that `/api/incidents` returns **401**.
- **Host hardening** (`compute.tf`, `backup.tf`). IMDSv2 required, encrypted root volume, daily EBS snapshots through Data Lifecycle Manager (7 retained by default).
- **TLS.** Caddy terminates TLS with automatic Let's Encrypt when `domain_name` is set. `deploy.sh` then sets `COOKIE_SECURE=true`.
- **Cost-driven single host.** One `t3.small` runs the same compose topology E2E tests against. `infra/aws/README.md` gives the cost rationale.
- **Status:** `infra/aws/README.md` says **"prepared, not deployed"**. Say exactly that in interviews.

**Rollback.** Dispatch the deploy workflow with an older SHA. Migrations are forward-only (Flyway, never edit an applied one), so a rollback across a schema change needs backward-compatible (expand/contract) migrations. That discipline is a next step, not yet exercised.

**Path to ECS, RDS and ElastiCache.**
- The app is already stateless: there is no HTTP session, real-time state is relayed through Redis, and the scheduler is guarded by an advisory lock.
- So the move is infrastructure only: ECS Fargate tasks behind an ALB (sticky sessions are not needed for REST; WebSockets just need ALB support), RDS PostgreSQL Multi-AZ with point-in-time recovery, ElastiCache Redis, Secrets Manager, and a private subnet with NAT or VPC endpoints.
- The deploy step becomes an ECS service update with a rolling or blue-green deployment.

### 3.16 nginx: same-origin, CSP, rate limiting, real IP and two pitfalls

**How it works** (`infra/nginx/default.conf`)
- **Same origin.** The SPA, `/api/` and `/ws` are all served from one host (ADR 12).
- **Security headers.** `X-Content-Type-Options`, `X-Frame-Options DENY`, `Referrer-Policy`, and a CSP: `default-src 'self'; script-src 'self'; ... connect-src 'self'; frame-ancestors 'none'`. Styles allow `'unsafe-inline'` (Angular Material) plus Google Fonts.
- **Rate limiting with a `map` key.** `map $uri $auth_limit_key` yields the client IP only for `/api/auth/(login|register)` and `""` otherwise. nginx does not limit requests whose key is empty. Configuration: `limit_req_zone ... rate=30r/m`, `burst=30 nodelay`, status 429.
  - Why a map: the obvious regex `location` for login never matched, because `location ^~ /api/` stops regex evaluation (lessons-learned).
- **Real IP.** Behind Caddy the TCP peer is the proxy. `set_real_ip_from` the private ranges plus `real_ip_recursive on` takes the right-most untrusted `X-Forwarded-For` address, so clients cannot spoof their IP and dodge the rate limit.
- **WebSockets.** `Upgrade`/`Connection` mapping and `proxy_read_timeout 1h`. Server STOMP heartbeats every 10 s keep idle sockets alive.
- **Caching.** Hashed assets get `expires 1y`. `index.html` gets `expires -1` (always revalidate).

**Pitfall 1: `add_header` inheritance.** A location that defines any `add_header` inherits none from the server level. Setting `Cache-Control` with `add_header` silently dropped the CSP. The fix was to use `expires` in locations.

**Pitfall 2: `$host` drops the port.** With `proxy_set_header Host $host`, Spring saw `Host: localhost` while the browser sent `Origin: http://localhost:8088`. The WebSocket same-origin check then failed with 403. The fix was `$http_host`.

**Limits.** Rate limiting is per nginx node and covers only login and register (`/refresh` is not limited). There is no HSTS header in nginx (Caddy terminates TLS and would be the place for it).

**At scale.** Move rate limiting to the ALB, a WAF or an API gateway with a shared counter. Add per-account login throttling in the app, because a per-IP limit does not stop distributed credential stuffing.

### 3.17 Security review: what was found and fixed

`docs/security.md` records a dedicated review pass covering auth, authorization, transactions, queries, error handling, frontend token handling and config. Each fix has a regression test. Summary:

- **High.**
  - *Deactivated admin restoring themselves.* A deactivated or demoted admin with a still-valid token could PATCH their own account back to active or ADMIN. Fix: refuse every self-change of `role`/`active`, plus `ActorGuard` DB re-checks for admin mutations.
- **Medium.**
  - *Two-tab refresh race.* It logged users out everywhere. Fix: the `revoked_reason` column and the 10 s grace window for `ROTATED` tokens only.
  - *Rewriting the SLA outcome.* Priority changes or escalation after resolution could turn BREACHED into MET. Fix: 422 on done incidents.
  - *Fallback JWT secret.* A built-in secret was only warned about. Fix: fail-fast `JwtSecretPolicy`, with the secret read from SSM in production.
  - *Redis outage broke incident creation.* Fix: `ResilientCacheErrorHandler`, including deferred writes.
  - *Benchmark switch ignored.* `spring.cache.type=none` had no effect (custom manager). Fix: `@ConditionalOnProperty`.
  - *Public demo account lockout.* Visitors could deactivate the demo accounts. Fix: `ims.demo.protected-emails` makes them immutable under the `demo` profile.
- **Low.**
  - *BCrypt's 72-byte limit.* 40 multibyte characters passed `@Size(max=72)` and caused a 500. Fix: `@MaxUtf8Bytes(72)`.
  - *First-response comment conflicts.* Fixed by the conditional bulk update.
  - *Login pinned a DB connection during BCrypt.* Fixed by making login non-transactional.

**Also found during development** (lessons-learned):
- Reuse detection was silently rolled back (`noRollbackFor`).
- STOMP SEND to `/topic/**` would let any client forge events. The interceptor now rejects every SEND, and `RealtimeIT` pins it.
- `@ExceptionHandler(Exception.class)` turned `AccessDeniedException` into 500s.

**Verified OK in the same review:**
- HS256 is pinned on both encode and decode, so there is no algorithm confusion.
- Rotation is atomic under a row lock.
- LIKE escaping and the sort whitelist are correct.
- There is no N+1.
- 500 responses are generic.
- The request id is validated.
- There are no unsafe DOM sinks.
- There is no open redirect through `returnUrl`.

---

## 4. Bugs I found and how (STAR)

### Story 1: The "55 ms after the response" cache mystery (Lettuce async eviction)
- **Situation.** `SlaPolicyIT` updated a policy and immediately read it back through the cache. It intermittently saw the old value, so the test needed a polling loop.
- **Task.** Find out why a committed `@CacheEvict(allEntries = true)` was not visible when the response returned.
- **Action.**
  - I ruled out advisor ordering: `TransactionAwareCacheDecorator` does defer `clear()` to the commit, and the commit happens before the controller returns.
  - I then decompiled Spring Data Redis's `DefaultRedisCacheWriter` with `javap -c` from `~/.m2`. On Lettuce, `put`, `evict` and `clear` take the async path without joining the future. Only `putIfAbsent`, `evictIfPresent` and `invalidate` block, and Spring's `Cache` javadoc documents exactly that.
  - I wrote `CommitAwareCache`, which keeps the after-commit timing but calls the blocking variants, and installed it via `CacheConfig#decorateCache`.
- **Result.** The response now never leaves before Redis acknowledges the `DEL`. The polling loop was removed and `CommitAwareCacheTest` pins the behavior. **Lesson:** read the contract of the layer below; "fire-and-forget" was documented, just not where I first looked.

### Story 2: Reuse detection that silently undid itself
- **Situation.** The rotation code revoked the token family on reuse and then threw `UnauthenticatedException` to return 401.
- **Task.** Verify that theft detection actually works end to end.
- **Action.** An IT presented a rotated token twice and found the family still valid. With default rollback rules, a runtime exception rolls the transaction back, including the revocation. I added `@Transactional(noRollbackFor = ApiException.class)` to both `RefreshTokenService#rotate` and `AuthService#refresh` (an outer transaction would otherwise mark the shared transaction rollback-only). I also added a `PESSIMISTIC_WRITE` lock on the token lookup so concurrent refreshes serialize.
- **Result.** `AuthIT#reusingARotatedTokenRevokesTheWholeFamily` passes, and a unit test pins the annotation so a refactor cannot remove it. **Lesson:** "throw to signal failure" and "commit a side effect" conflict by default in Spring.

### Story 3: Two tabs logged users out (the grace window)
- **Situation.** Playwright runs, and real double reloads, logged users out. A reload started before the first refresh response was stored, replayed the already-rotated cookie, and reuse detection revoked the family.
- **Task.** Keep theft detection while tolerating benign races.
- **Action.** I recorded *why* each token was revoked (`V2__refresh_token_rotation.sql`: `ROTATED`, `LOGOUT`, `REUSE`, `DEACTIVATED`). Only `ROTATED` tokens presented within `refresh-reuse-grace` (10 s) get a plain 401 without revoking the family. Logout and deactivation never get grace, and pre-migration rows (NULL reason) get none. The row lock makes the race deterministic: the loser always sees the winner's rotation. ITs move `revoked_at` back in the database instead of sleeping.
- **Result.** Racing tabs no longer kill the session. Replays after 10 s, or of logged-out tokens, still revoke the family (`AuthIT` has five tests on this). The accepted tradeoff, documented in ADR 16, is a 10-second blind spot.

### Story 4: A deactivated admin could reinstate themselves
- **Situation.** During the security review I asked what a JWT's role claim really is. It is a cached fact, valid for up to 15 minutes.
- **Task.** Close the window in which a deactivated or demoted admin could keep acting.
- **Action.** I found that a deactivated admin with a valid token could `PATCH` their own account back to `active=true`, because the self-check only blocked deactivation and demotion. I refused every self-change of `role`/`active`, and added `ActorGuard#requireActiveAdmin`, which re-loads the caller from the DB for every admin-only mutation.
- **Result.** The privileged writes are closed immediately. Ordinary reads keep the cheap token-only path (ADR 15). **Lesson:** cached authorization facts can be used to undo their own revocation.

### Story 5: WebSockets worked on `ng serve` but returned 403 behind nginx
- **Situation.** Behind nginx on port 8088, the `/ws` handshake returned 403. REST worked fine.
- **Task.** Find out why the same-origin check failed.
- **Action.** I compared the headers Spring received: `Host: localhost` against `Origin: http://localhost:8088`. nginx's `$host` strips the port. I switched every `proxy_set_header Host` to `$http_host`, and the contract now notes that a reverse proxy must forward the original Host.
- **Result.** Handshakes pass, and the same-origin check is still enforced. `RealtimeIT#handshakeOriginsAreSameOriginPlusTheConfiguredList` covers the origin rules.

### Story 6: The production build was unstyled, but only under the CSP
- **Situation.** The compose build rendered without global styles (`.page`, `.surface-card`). Unit tests passed.
- **Task.** Find out why styles worked in development and not in the container.
- **Action.** Angular's critical-CSS inlining loads the stylesheet with `<link media="print" onload="this.media='all'">`. `script-src 'self'` blocks inline event handlers, so the stylesheet stayed print-only. I disabled `optimization.styles.inlineCritical` in `angular.json` rather than weakening the CSP, and added `e2e/tests/smoke.spec.ts`, which asserts a computed style and the absence of CSP console errors.
- **Result.** Styles apply, the CSP stays strict, and this class of regression is caught in CI.

### Story 7: A Redis outage turned successful requests into 500s
- **Situation.** Incident creation reads the cached SLA policies, so with Redis down every create failed with 500.
- **Task.** Make the cache an optimization, never a dependency.
- **Action.**
  - I added `ResilientCacheErrorHandler`, which falls through to the DB and logs at most once a minute.
  - A test showed the handler covered `get` but not the deferred after-commit `put`. That runs in a transaction synchronization, outside the cache aspect, and threw from `commit()` after the data was already committed.
  - I routed deferred failures in `CommitAwareCache` to the same handler.
  - I wrote `CacheOutageTest`, which gives the real `CacheConfig` a connection factory that refuses every connection. That reproduces an outage without stopping the shared Redis container, which would break every other IT.
  - I also set `spring.data.redis.timeout=2s` (Lettuce's default is 60 s).
- **Result.** During an outage, requests succeed with more DB reads (ADR 18).

### Story 8: The comment button reloaded the page (found by E2E)
- **Situation.** The Playwright lifecycle spec could not post a comment. Clicking "Comment" reloaded the page.
- **Task.** Find why a form that "worked" in component tests failed in a browser.
- **Action.** `(ngSubmit)` only fires with `NgForm` or `FormGroupDirective`. The composer used standalone `FormControl`s in a plain `<form>`, so the browser did a native submit. I switched to handling the native `submit` event with `preventDefault()`.
- **Result.** Comments post, and the lifecycle spec guards it. **Lesson:** this is exactly what the E2E layer is for.

---

## 5. Likely interview questions with model answers

### System design

**1. Walk me through the architecture.**
SPA, then nginx (same origin), then N stateless Spring Boot instances, then Postgres as the system of record. Redis caches SLA policies and analytics and carries after-commit events between instances. Each instance relays those events to its own STOMP sessions. An advisory-locked scheduler flags SLA breaches. Then walk through section 2.

**2. Why a modular monolith, not microservices?**
One team and one bounded context, with transactions that span incident, audit and notification. In one process that is one ACID transaction. Split across services it becomes a saga or an outbox. Microservices would add network failure modes, distributed tracing needs and deployment overhead with no scaling benefit at this size. Package-by-feature boundaries (ADR 1) keep a later split possible. `realtime` or `analytics` would be the first candidates because they already communicate through events or read-only queries.

**3. What breaks first under load?**
I would measure rather than guess: `scripts/benchmark/run.sh` drives k6 through nginx, and the Grafana dashboard has panels for p95 latency, pool pending connections and cache hit rate (results in `docs/benchmarks.md`). The structural candidates are:
- **The DB connection pool.** It is untuned, so HikariCP's default of 10 per instance applies.
- **Count queries and offset pagination.** These grow with table size.
- **Trigram search on `description`.**
- **Analytics on a cache miss.** Full-table aggregates.
- **The synchronous after-commit Redis publish** on the request thread.
- **BCrypt CPU** during login bursts.

The pool and analytics are the first I would check.

**4. How does it scale horizontally? What state lives in an instance?**
There is no HTTP session, and tokens are self-contained. Per-instance state:
- STOMP sessions and the in-memory simple broker. Fan-out goes through Redis, so any instance can serve any client.
- The scheduler. Every instance runs it, and the advisory lock elects one per tick.
- Nothing else.

Compose runs two instances to prove it.

**5. How do you guarantee a notification is delivered?**
The **notification** is guaranteed: it is a row written in the same transaction as the change (`NotificationService#createFor`, `MANDATORY`). The **live push** is at-most-once (Redis pub/sub). The client gets the true state from the database on sign-in or reload. To guarantee the push I would add a transactional outbox with a relay to Kafka or Redis Streams (consumer offsets, so at-least-once), and reconcile on reconnect. The client already de-duplicates by id and version, so duplicates are harmless.

**6. What if Redis is down?**
- *Cache:* `ResilientCacheErrorHandler` falls through to Postgres, logging at most once a minute, and deferred writes are covered too (`CacheOutageTest`).
- *Real-time:* `RealtimePublisher` catches the failure and the push is skipped. Data and notifications are committed anyway.
- *Timeouts:* Redis timeouts are 2 s, so requests do not hang for Lettuce's 60 s default.
- *What the user sees:* no live updates until Redis returns. A reload shows the correct state.
- *Not handled:* automatic re-subscription is left to Spring's `RedisMessageListenerContainer`, and pushes missed during the outage are not replayed.

**7. What if Postgres is down?**
The app is down for writes and reads. It is the system of record, and I would not pretend otherwise. The readiness probe (`/actuator/health/readiness` on 8081) reports it, and the Docker healthcheck uses it. In production I would use RDS Multi-AZ for failover and point-in-time recovery. Today's backup is daily EBS snapshots (`backup.tf`), which can lose up to a day of data.

**8. How would you add multi-tenancy?** **Not implemented.**
- Add a `tenant_id` column on every tenant-owned table, leading every index (`(tenant_id, status, created_at)` and so on).
- Put a `tenant` claim in the JWT. A filter sets it into a request-scoped context and into Postgres with `SET LOCAL app.tenant_id`.
- Enforce it in two layers: application filters (Hibernate `@Filter` or a base `Specification`), plus **Postgres row-level security** policies, so a missed filter cannot leak data.
- Make SLA policies per tenant.
- Prefix cache keys with the tenant, and use per-tenant STOMP topics (`/topic/tenant.{id}.incidents`) with the subscribe check validating the claim.
- The advisory-locked scanner either scans all tenants or uses a lock key per tenant.
- Big tenants could later move to their own schema or database.

**9. How do you handle clock skew across instances?**
Each instance stamps `createdAt`, due dates and audit times from its own `Clock` (`ClockConfig`). The SLA scanner also uses the app clock, not the DB's `now()`. Skew therefore shifts timestamps and breach detection by the skew amount, and which instance wins the advisory lock varies by tick. Mitigations:
- NTP everywhere (on AWS, the Amazon Time Sync Service), which keeps skew small relative to 60 s ticks and minute-level SLAs.
- If tighter guarantees were needed, use the database as the single time source (`now()` / `clock_timestamp()` in inserts and the scanner) at the cost of easy test determinism.

Ordering never relies on timestamps alone: pagination has an `id` tie-breaker, and concurrency uses versions, not times.

**10. Why Redis pub/sub instead of a RabbitMQ STOMP relay?**
Redis already exists for caching, and pub/sub is enough for at-most-once fan-out of hints. A broker relay would move subscriptions and sessions into RabbitMQ, which is more robust and has durable queues, but it is another stateful service to run and secure. It becomes the upgrade if pushes must be durable.

**11. How would you take this to 100x?**
In order:
1. Pool tuning and query and index work, guided by benchmarks.
2. Keyset pagination.
3. Analytics rollups.
4. Move SLA scanning to chunked transactions with `SKIP LOCKED`.
5. An outbox and Kafka for events.
6. Read replicas for list and search.
7. A search engine if ranking matters.
8. Managed infrastructure (ECS, RDS Multi-AZ, ElastiCache).
9. A dedicated real-time tier if socket counts dominate.

### Backend

**12. Why does the client send a version if JPA already has `@Version`?**
`@Version` only protects this transaction's read-to-write window. The client's version protects the user's think time: they saw v3, and someone saved v4 while they were deciding. Without it, the server would read v4, apply the change and save v5, silently overwriting what the user never saw.

**13. Why isn't the first-response update version-bumped?**
Posting a reply should never fail because someone else edited the title meanwhile. A JPQL bulk update skips `@Version`, and `where firstResponseAt is null` makes it a compare-and-set with exactly one winner. The managed entity is refreshed so the stale `null` is not flushed back. The tradeoff is that other clients keep a valid version although that field changed (ADR 19).

**14. Why a plain `@EventListener` for notifications but `AFTER_COMMIT` for real-time?**
Notification rows must be atomic with the change, so they are written synchronously in the same transaction. Pushes and metrics must only ever reflect committed data, so they run after commit. `RealtimeIT#nothingIsPublishedWhenTheTransactionRollsBackAfterTheEventWasPublished` proves the split.

**15. What happens if an after-commit listener throws?**
The data is already committed, but the exception propagates to whoever called `commit()`, which would turn a successful request into a 500. So `RealtimePublisher` catches everything, and `CommitAwareCache` routes deferred cache failures to the error handler.

**16. Why is `login` not transactional?**
BCrypt is deliberately slow (about 100 ms of CPU). Inside a transaction, each login would hold a pooled connection that long, and a burst would drain the pool. The lookup and the token insert each run in their own short transaction. `AuthServiceTest` pins this.

**17. Why `noRollbackFor` on refresh?**
Reuse detection revokes the family and then throws to return 401. With default rules, that rollback would undo the revocation.

**18. Why 404 instead of 403 for other people's incidents?**
So that requesters cannot enumerate ids or learn that an incident exists. 403 remains for capability checks, which reveal no data.

**19. How do you validate sorting and paging input?**
The sort is checked against a whitelist (`SortSupport#validated`), returning 400 with the allowed list. `id` is appended as a tie-breaker. The page size is capped at 100 by Spring Data configuration. Filters bind to enums, and bad values are 400 `BAD_REQUEST`.

**20. How did you avoid N+1 queries?**
`@EntityGraph` fetch-joins the to-one reporter and assignee on the list and detail queries. Recipients are batch-loaded. An IT counts the prepared statements (at most 2 for a page) using Hibernate statistics. `open-in-view=false` stops lazy loading outside transactions.

**21. Why records, constructor injection and no Lombok?**
Records are immutable DTOs with no generated-code magic. Constructor injection makes dependencies explicit and lets unit tests build objects without Spring. These are project conventions in `CLAUDE.md`.

### Database

**22. Explain your indexes. Which is the most interesting?**
They are chosen per query (section 3.9). The most interesting are:
- The **partial index** for the SLA scanner, which covers only active, unbreached rows, so it stays tiny however much history accumulates.
- The **trigram expression indexes** on `lower(title)` and `lower(description)`, which must match the query expression exactly.

**23. Why `pg_trgm` and not full-text search?**
Users search for fragments such as hostnames, error codes and ticket text, and need substring matching. FTS tokenizes and stems, so a fragment like `srv-0` would not match. The cost is no relevance ranking.

**24. How do you stop users injecting LIKE wildcards?**
`SearchPatterns#contains` escapes `%`, `_` and `\`, and the query uses `ESCAPE '\'`. Values are always bound parameters, so SQL injection is not possible either.

**25. Why enums as `VARCHAR` + `CHECK`?**
They are readable in psql, and adding a value is a constraint change rather than `ALTER TYPE` (ADR 14). Hibernate maps them with `EnumType.STRING`. The cost is no type-level enforcement beyond the CHECK.

**26. Can an admin edit the audit log?**
Not through the app or the app's normal SQL. The trigger rejects `UPDATE` and `DELETE`. Honest limits: it does not cover `TRUNCATE`, the schema owner can drop the trigger, and the app connects as the owner. Next steps are separate DB roles, an INSERT-only grant, and hash-chaining or WORM export.

**27. Advisory lock vs `SELECT ... FOR UPDATE SKIP LOCKED` vs ShedLock?**
- **Advisory lock:** elects one runner with zero dependencies, and the transaction-scoped variant cannot leak.
- **`SKIP LOCKED`:** lets several runners share rows, which is better at volume.
- **ShedLock:** portable across databases and adds a lock table, which is unnecessary on Postgres.

**28. How are migrations run with two instances?**
By Flyway at startup. Compose starts `api-2` only after `api-1` is healthy, and Flyway also serializes concurrent migrators with its own database lock. Applied migrations are never edited (V2 adds `revoked_reason` rather than changing V1). **Not yet practiced:** expand/contract migrations for zero-downtime rolling deploys.

### Security

**29. Why JWT plus a refresh cookie instead of server sessions?**
Stateless horizontal scaling and a short-lived bearer token, with the long-lived credential kept where JavaScript cannot read it. The costs are revocation latency (15 minutes for non-admin actions) and the refresh machinery. A Redis-backed session would be a legitimate alternative.

**30. If the access token is in memory, are you safe from XSS?**
No, and I would say so. XSS can call the API while the page is open, and can even call `/refresh` (the browser attaches the cookie) and read the new token. What in-memory storage prevents is a token persisting in storage for later theft. HttpOnly prevents the refresh token from being exfiltrated. The real XSS defense is a strict CSP (`script-src 'self'`, no inline scripts) plus Angular's escaping, with no unsafe sinks.

**31. Why is CSRF protection off?**
The API authenticates by `Authorization` header, which browsers never send automatically. The two cookie endpoints are protected by `SameSite=Strict` and `Path=/api/auth`. If cookie authentication were added for the API itself, I would turn CSRF tokens back on.

**32. How does reuse detection work, and what does the grace window cost?**
Covered in section 3.1. The cost is that a replay within 10 s of a legitimate rotation is not detected on that attempt. It is only for `ROTATED` tokens, and a later replay still kills the family.

**33. How would you revoke a user's access immediately?**
- Today: deactivation revokes all refresh tokens at once and blocks admin actions at once, but ordinary access lasts until the access token expires (15 min or less).
- For instant revocation: a per-user `tokens_valid_after` timestamp checked against `iat` (one cached lookup), or a `jti` denylist in Redis with a TTL equal to the access TTL.

**34. HS256: what about key rotation and other services?**
The algorithm is pinned on both sides, so there is no algorithm confusion, and the secret is validated at startup. **Not implemented:** rotation through `kid`. For multiple verifiers I would use RS256 or EdDSA with a JWKS endpoint, so services verify without being able to sign.

**35. How do you secure the WebSocket?**
- No cookie authentication on the handshake, so cross-site WebSocket hijacking has nothing to ride on.
- A same-origin handshake, plus a configured allow-list.
- A JWT on STOMP CONNECT, checked by the same decoder as REST.
- A SUBSCRIBE allow-list: `/topic/incidents` for staff only, and the user's own queue.
- Every SEND rejected.

All of this is in `StompAuthChannelInterceptor`, and rejections become an ERROR frame plus a closed socket.

**36. How do you protect against brute-force logins?**
- An nginx per-IP limit on login and register (30 requests per minute, burst 30, 429).
- BCrypt.
- Generic error messages.
- Equal timing for unknown emails (a dummy hash).
- The `ims.auth.login{outcome}` metric for alerting.

**Gaps:** no per-account lockout or CAPTCHA, `/refresh` is not rate limited, and the limit is per nginx node.

**37. Is the refresh token bound to a device?** **Not implemented.** Binding to a device or client fingerprint (or DPoP-style proof-of-possession) would make a stolen cookie useless elsewhere, at the cost of complexity and false positives when networks change. Next, I would add a "sessions" view listing families with their user agents, plus per-family revocation.

### Frontend

**38. Why signal stores instead of NgRx?**
Signals are Angular's native reactivity. A store is a class with private writable signals, public read-only ones and `computed` views, with far less boilerplate. RxJS is still used where streams fit (`switchMap` cancellation, debouncing). I would pick NgRx for a large team or complex cross-feature state that needs DevTools and strict action logs.

**39. How does the interceptor avoid ten refreshes for ten concurrent 401s?**
`AuthStore#refresh` caches the in-flight observable with `shareReplay`. All callers subscribe to the same request, `finalize` clears it, and each original request is retried once with the new token. Auth endpoints are excluded to avoid loops.

**40. What does zoneless change?**
There is no `zone.js` monkey-patching of async APIs. Change detection runs on signal changes, template events and explicit triggers. The benefits are less overhead, cleaner stack traces and more predictable rendering. Code has to put state in signals (or mark for check) rather than mutate plain fields from `setTimeout`. Tests need explicit `detectChanges()` at certain points.

**41. Why put filters in the URL?**
Shareable, bookmarkable, reload-safe and back-button-friendly. The URL is the single source of truth, the filters are a `computed` from query params, and parsing validates everything so a hand-edited URL cannot break the page.

**42. How does the real-time client survive token expiry?**
`beforeConnect` awaits `ensureFreshToken()` (refreshing within 30 s of expiry) on every connect and reconnect. Reconnects use exponential backoff from 1 s to 30 s, and heartbeats are 10 s.

**43. How does the UI handle a 409?**
`incident-detail.ts#run` recognizes `STALE_VERSION`, shows "Updated by someone else, reloaded" and re-fetches. The global toast skips that code. Other 409s (such as `INVALID_TRANSITION`) and 422s are shown by the global interceptor.

### Testing

**44. Why Testcontainers and not H2?**
The code relies on Postgres features (trigram indexes, advisory locks, triggers, JSONB, FILTER, `generate_series`) and on `ddl-auto=validate` against the real schema. H2 would pass tests that production would fail.

**45. How do you keep integration tests fast and independent?**
One shared context and one container pair. Every test creates its own uniquely named data and never truncates tables. The scanner is disabled so it cannot race tests. Counting tests scope their counts to their own data.

**46. How do you test time-based logic?**
An injected `Clock` everywhere: fixed clocks in unit tests, and moving the data (due dates, `revoked_at`) relative to now in ITs. Never `sleep`.

**47. How do you test WebSockets without flakiness?**
A real STOMP client against the random port. A probe-until-delivered handshake works around the asynchronous SUBSCRIBE, and blocking queues have timeouts. Negative assertions use short polls. In E2E, `routeWebSocket` stubs the socket to make the stale-version scenario deterministic.

**48. What does E2E cover that ITs cannot?**
The real nginx config (CSP, `$http_host`, rate limits), the browser cookie flow and rotation, the Angular forms (the `ngSubmit` bug) and the two-instance topology.

### DevOps

**49. Walk me through CI/CD.**
Backend `verify`, frontend tests and build, E2E on compose, then images to GHCR tagged by SHA. Deploy runs after green CI on `main`: OIDC into AWS, SSM Run Command executes `deploy.sh` with that SHA, and a smoke test expects a 401 from a protected endpoint. The AWS side is prepared but not live.

**50. Why OIDC and SSM?**
OIDC means no long-lived AWS keys in GitHub, and the role is trusted only for this repository's `production` environment. SSM means no SSH port, no keys to manage, IAM-authenticated and audited access, and a deploy role that can run one document on one instance.

**51. Where do secrets live?**
Terraform generates them into SSM Parameter Store as `SecureString`. `deploy.sh` reads them on the host into a `0600` `.env`. Nothing secret is in GitHub or the repository, and the app refuses to start with a placeholder JWT secret.

**52. Why a single EC2 host? Isn't that a single point of failure?**
Yes, deliberately: it is a portfolio demo and cost drives the choice (`infra/aws/README.md`). It runs the exact compose topology that CI tests. The app is already stateless, so the move to ECS Fargate, RDS Multi-AZ and ElastiCache is infrastructure-only.

**53. How do you roll back?**
Re-run the deploy with an earlier SHA (the images are immutable by SHA). The DB is forward-only, so safe rollback depends on backward-compatible migrations. That discipline is listed as a next step.

### Behavioral and "why"

**54. What was the hardest bug?**
The Lettuce async eviction (Story 1). It needed bytecode-level reading of a library to explain a 55 ms window, and the fix had to keep the after-commit timing.

**55. Tell me about a decision you reversed.**
Pick one:
- strict reuse detection to a grace window (Story 3);
- a default dev JWT secret with a warning to fail-fast startup (ADR 17);
- a transactional login to a non-transactional one.

Each was driven by evidence: a failing E2E run, a review finding, or reasoning about pool exhaustion.

**56. What would you change if you started again?**
- Build in the transactional outbox from day one, rather than adding pub/sub and planning the outbox.
- Use keyset pagination for the main list.
- Commit the SLA scanner per incident.
- Run with separate DB roles (migrator, app) from the start.
- Add tracing early.

Everything else I would keep: Postgres-only testing, the version-in-body contract, the after-commit discipline.

**57. How did you make sure the code is right, beyond tests?**
- A written API contract and ADRs before code.
- A dedicated security review pass whose findings were each fixed with a regression test (`docs/security.md`).
- A lessons-learned log for every non-obvious problem.

If you used AI assistance anywhere (for example in that review), say so plainly and explain how you verified and understood each change. Interviewers value honesty and ownership over pretending.

**58. What tradeoff are you least comfortable with?**
At-most-once pushes, combined with the client not reconciling on reconnect. The data is safe, but a user can miss a live update until they reload. It is the first thing on the next-steps list.

---

## 6. Known limitations and next steps (prioritized)

1. **No reconciliation on WebSocket reconnect.** The contract says clients re-fetch after a reconnect, but `RealtimeService` `onConnect` only re-subscribes. *Next:* on every reconnect after the first connect, emit a "resync" signal so `NotificationStore` refreshes the unread count and the list and detail stores reload.
2. **At-most-once real-time.** *Next:* a transactional outbox and relay to Redis Streams or Kafka, with consumer offsets. The client is already idempotent.
3. **The SLA scanner rolls back the whole batch on one conflict, and can starve on a hot row.** *Next:* per-incident transactions, `FOR UPDATE SKIP LOCKED`, and looping until there are no candidates.
4. **Not deployed, and a single host when it is.** No HA, Postgres on the same VM, daily snapshots instead of point-in-time recovery. *Next:* go live, then ECS, RDS Multi-AZ and ElastiCache.
5. **Token lifecycle gaps.**
   - 15-minute revocation latency for non-admin actions.
   - Sockets outlive tokens.
   - No signing-key rotation.
   - Refresh tokens are not device-bound.
   - No purge of expired `refresh_tokens`.
   - The tab that loses a race does not retry its refresh.
6. **Observability gaps.** No tracing, no alerts, no Prometheus or Grafana in the AWS stack, no log shipping.
7. **Rate limiting is coarse.** Only login and register, per nginx node and per IP. No per-account throttling, and `/refresh` is unlimited.
8. **Audit tamper resistance.** No TRUNCATE trigger, and the app uses the owner role. Separate roles and hash-chaining are not implemented.
9. **List scalability.** Offset pagination with exact counts. Search is unranked, and trigram indexing on `description` adds write cost.
10. **Analytics.** Computed on demand over the whole table, with only a 30 s TTL and no stampede control. *Next:* rollups or a background refresher.
11. **Batch inserts.** `hibernate.jdbc.batch_size: 50` is configured, but `IDENTITY` ids prevent Hibernate from batching inserts. Moving to sequences with `allocationSize` would allow it.
12. **No zero-downtime migration discipline** (expand/contract) yet. HikariCP is untuned.
13. **Product scope.** No multi-tenancy, no email or Slack notifications, no attachments, no i18n, and Material icon fonts load from Google at runtime.

---

## 7. Whiteboard cheat sheet

```mermaid
flowchart LR
  B[Angular 21 SPA<br/>signals, in-memory JWT] -- "HTTPS /api, WSS /ws" --> C[Caddy TLS<br/>AWS only]
  C --> N[nginx<br/>SPA + proxy, CSP,<br/>login rate limit]
  N --> A1[api-1]
  N --> A2[api-2]
  subgraph API["Spring Boot 4.2 (stateless)"]
    A1
    A2
  end
  A1 & A2 -- "tx: incident + audit + notifications" --> PG[(Postgres 17<br/>Flyway, pg_trgm,<br/>append-only audit)]
  A1 & A2 -- "AFTER_COMMIT publish ims:events" --> R[(Redis 7<br/>cache + pub/sub)]
  R -- "subscribe, relay to local STOMP" --> A1 & A2
  A1 -. "advisory lock: 1 scanner per tick" .-> PG
  P[Prometheus/Grafana] -- ":8081/actuator/prometheus" --> A1 & A2
```

**Numbers and facts to remember (all configuration values from the code):**

| # | Fact | Value | Where |
|---|---|---|---|
| 1 | Access token TTL (HS256 JWT, in memory) | 15 min | `ims.jwt.access-ttl` |
| 2 | Refresh token TTL (opaque, SHA-256 hashed, rotating) | 7 days | `ims.auth.refresh-ttl` |
| 3 | Refresh reuse grace (ROTATED tokens only) | 10 s | `ims.auth.refresh-reuse-grace` |
| 4 | Minimum JWT secret length | 32 bytes | `JwtSecretPolicy.MIN_BYTES` |
| 5 | SLA policies, response / resolution minutes | P1 15/240, P2 60/480, P3 240/1440, P4 480/4320 | `V1__init.sql` |
| 6 | AT_RISK threshold | less than 25% of the resolution window left | `SlaCalculator#stateOf` |
| 7 | SLA scan interval / batch size / lock key | 60 s fixed delay / 200 / `0x494D53534C41` ("IMSSLA") | `ims.sla.scan-interval`, `SlaScanner` |
| 8 | Cache TTLs | analytics 30 s, slaPolicies 10 min, default 10 min | `ims.cache` |
| 9 | Redis command and connect timeout | 2 s | `spring.data.redis.timeout` |
| 10 | Page size default / max; sort whitelist | 20 / 100; `createdAt, updatedAt, priority, status, resolutionDueAt` | `application.yml`, `IncidentService.SORTABLE` |
| 11 | STOMP heartbeats; client reconnect backoff | 10 s both ways; 1 s doubling to a 30 s cap | `WebSocketConfig`, `realtime.service.ts` |
| 12 | Client token refresh skew; real-time list debounce | 30 s; 500 ms | `auth.store.ts`, `incident-list.store.ts` |
| 13 | nginx login and register limit | 30 req/min per IP, burst 30, 429 | `infra/nginx/default.conf` |
| 14 | Ports | API 8080, management 8081 (not proxied), compose web 8088 | `application.yml`, `docker-compose.yml` |
| 15 | BCrypt password limit | 72 UTF-8 bytes (`@MaxUtf8Bytes`) | `api-contract.md` |
| 16 | Cache error log rate | at most 1 WARN per minute | `ResilientCacheErrorHandler.LOG_INTERVAL` |

**Five one-liners to say out loud:**
- "A stale version is a visible 409, never a silent overwrite."
- "The audit and notifications commit with the change; pushes happen only after the commit."
- "The database is the truth; the WebSocket is a hint."
- "Other people's incidents are 404, not 403."
- "The cache and Redis are optimizations, never dependencies."

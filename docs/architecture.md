# Architecture

## System overview

```mermaid
flowchart LR
  subgraph Browser
    SPA[Angular SPA<br/>signals stores, STOMP client]
  end
  subgraph Edge
    NGX[nginx<br/>static files + reverse proxy]
  end
  subgraph App["Spring Boot API (1..n instances)"]
    API[REST controllers<br/>Spring Security JWT]
    WS[STOMP broker<br/>/topic, /user/queue]
    SVC[Domain services<br/>@Transactional]
    SCHED[SLA scanner<br/>@Scheduled + advisory lock]
    PUB[After-commit event publisher]
  end
  PG[(PostgreSQL<br/>Flyway, pg_trgm)]
  RD[(Redis<br/>cache + pub/sub)]
  PROM[Prometheus / Grafana]

  SPA -- HTTPS /api --> NGX --> API
  SPA -- WSS /ws --> NGX --> WS
  API --> SVC --> PG
  SCHED --> SVC
  SVC -- domain events --> PUB -- publish --> RD
  RD -- subscribe --> WS
  SVC -- "@Cacheable" --> RD
  PROM -- ":8081/actuator/prometheus" --> App
```

**Style:** a modular monolith, packaged by feature (`auth`, `user`, `incident`, `comment`, `sla`, `audit`, `notification`, `analytics`, `realtime`, `common`). One deployable keeps operations simple. Feature boundaries keep it splittable later.

## Key request flow: assign an incident

1. `POST /api/incidents/42/assign {version: 3, assigneeId: 7}` arrives with a JWT, and Spring Security validates its signature and expiry.
2. `IncidentService.assign` runs in **one transaction**. It loads the incident, checks authorization, validates the assignee, and checks that `version` matches. It mutates the entity and writes an `audit_events` row and the `notifications` rows. Hibernate's `@Version` check guards against lost updates between the read and the write.
3. On commit, an `@TransactionalEventListener(AFTER_COMMIT)` publishes `IncidentEvent` and `NotificationDto` to the Redis channel. If the transaction rolls back, nothing is published, so clients never see phantom updates.
4. Every API instance subscribes to that channel and forwards messages to its locally connected STOMP sessions (`/topic/incidents` and `/user/{id}/queue/notifications`).
5. The analytics cache is TTL-based, so it is not evicted per write (see the tradeoffs below).

## Decisions and tradeoffs (ADR summary)

| # | Decision | Why | Cost / alternative considered |
|---|---|---|---|
| 1 | Modular monolith, not microservices | One team, one bounded context. It avoids distributed transactions and keeps the operational load small | Can't scale features independently. Package boundaries keep a future split possible |
| 2 | Stateless JWT access token (15 min) + rotating opaque refresh token in an HttpOnly cookie | Access tokens need no session store, so instances scale horizontally. The refresh cookie can't be read by JS (XSS). Rotation plus reuse detection limits token theft | A deactivated user keeps access for up to 15 min. A denylist was rejected as unnecessary at this scale |
| 3 | Access token kept in memory only (not localStorage) | It isn't left in persistent storage where XSS could read it. A page reload calls `/refresh` | One extra request per page load |
| 4 | Optimistic locking (`@Version`), with the client sending the `version` it saw | Agents often work the same ticket at once. A lost update must be a visible 409, not a silent overwrite | The client has to handle 409 by reloading. Pessimistic locks were rejected (contention, held across user think time) |
| 5 | Explicit status state machine (enum + transition table) | The rules are visible and unit-testable in one place, and invalid transitions are 409 | Less flexible than configurable workflows, which this project doesn't need |
| 6 | Audit rows written in the **same transaction** as the change; a DB trigger makes the table append-only | The audit can't drift from the data, and history can't be edited through the app | Writes are a little heavier. CDC/outbox was rejected as overkill |
| 7 | Events published **after commit** via Redis pub/sub | No phantom notifications on rollback. Multi-instance WebSocket fan-out without a full message broker | Pub/sub is at-most-once: a crashed instance can drop a push. Notifications are **also persisted**, so clients recover on reload. A transactional outbox + Kafka would give at-least-once; noted as a scale-up path |
| 8 | Redis cache for the analytics summary with a 30s TTL instead of evict-on-write | Aggregations are the most expensive queries. Under write load, evict-on-write would make the cache useless | The dashboard can be up to 30s stale, which is acceptable for a dashboard. Real-time updates cover incident views |
| 9 | Substring search with `pg_trgm` GIN indexes | Fast `ILIKE '%term%'` with no extra infrastructure | Not relevance-ranked. Elasticsearch/OpenSearch is the upgrade path if ranking is needed |
| 10 | SLA scanner as `@Scheduled` + `pg_try_advisory_xact_lock` | Only one instance scans per tick and no extra dependency (ShedLock, Quartz) is needed | Polling granularity is the tick interval (60s) |
| 11 | Angular signals-based stores instead of NgRx | Less boilerplate. Signals are Angular's native reactivity primitive | No Redux devtools time travel. Fine for this app's state size |
| 12 | Same-origin deployment (nginx serves the SPA and proxies `/api`, `/ws`) | No CORS configuration. The cookie can be `SameSite=Strict` | The SPA and API share a domain |
| 13 | Actuator on a separate management port (8081) | Metrics and health aren't exposed through the public proxy | Prometheus needs network access to the internal port |
| 14 | Enums stored as `VARCHAR` + `CHECK` (not PG enums) | Readable, and new values only need a constraint change | No type-level enforcement beyond the CHECK |
| 15 | Role changes and deactivation take effect within the 15-minute access token TTL for ordinary requests; **admin-only mutations re-check the caller in the database** (`ActorGuard.requireActiveAdmin`) | The role is read from the JWT without a database round trip, which keeps reads cheap. Privileged writes (user create/patch, SLA policy PUT) are rare, so a lookup there closes the window in which a deactivated or demoted admin could keep acting, or restore their own account. Self-changes of `role`/`active` are refused outright | A demoted agent can still work incidents for up to 15 min. A token denylist or a per-request user lookup was rejected as unnecessary at this scale |
| 16 | A short grace period (`ims.auth.refresh-reuse-grace`, 10s) for a just-rotated refresh token | Two tabs, or a reload racing the first refresh response, replay a token that was legitimately rotated moments ago. Treating that as theft logged real users out. Only tokens revoked by *rotation* get the grace (new column `revoked_reason`), and the loser still gets a 401 | An attacker who replays a stolen token within 10 s of its rotation is not detected on that attempt (the legitimate client's next refresh is unaffected, and any later replay revokes the family) |
| 17 | No built-in JWT secret: startup fails for a missing, short or placeholder secret unless the `dev`/`test`/`demo` profile (or `ims.jwt.allow-insecure-secret`, local compose only) is active | A default signing key in the repository is a forgeable-admin-token bug waiting for a deployment that forgot to override it. Failing fast turns that mistake into an obvious startup error | Running locally needs `-Dspring-boot.run.profiles=dev` or an `IMS_JWT_SECRET` |
| 18 | The Redis cache is best effort: a `CacheErrorHandler` logs (at most once a minute) and falls through to the database, including for the deferred after-commit writes | Incident creation reads the cached SLA policies, so a Redis outage would otherwise fail every create with a 500 | During an outage the cache is bypassed (more DB reads), and an eviction that fails leaves the stale entry in Redis until its TTL (at most 10 min) |
| 19 | `first_response_at` set by a comment is a conditional bulk update that does not bump `version` | Posting a reply must not fail with STALE_VERSION because somebody else edited the incident meanwhile | Other clients holding the old version do not get a 409 for this field; they see it on their next load or push |

## Data model

```mermaid
erDiagram
  users ||--o{ incidents : reports
  users ||--o{ incidents : "assigned to"
  users ||--o{ incident_comments : writes
  users ||--o{ refresh_tokens : owns
  users ||--o{ notifications : receives
  incidents ||--o{ incident_comments : has
  incidents ||--o{ notifications : about
  users ||--o{ audit_events : "acts in"
  sla_policies ||..o{ incidents : "due dates derived from"
```

The schema lives in `backend/src/main/resources/db/migration` (Flyway). Indexes are chosen per query: the list view (`status, created_at`), the "my queue" view (`assignee_id, status`), the SLA scanner (a partial index on active, unbreached rows) and search (trigram GIN on `lower(title)` and `lower(description)`).

## Roles

| Capability | REQUESTER | AGENT | ADMIN |
|---|---|---|---|
| Create incident, comment on own incidents | ✓ | ✓ | ✓ |
| View incidents | own only | all | all |
| Assign, transition, escalate, edit, internal notes | confirm/reopen own resolved | ✓ | ✓ |
| Dashboard, incident history, live incident feed | | ✓ | ✓ |
| Manage users, SLA policies, global audit log | | | ✓ |

## Milestones

| | Scope | Exit criteria |
|---|---|---|
| M0 | Contracts, schema, repo scaffold, CI skeleton | Docs reviewed, builds green |
| M1 | Backend MVP: auth/RBAC, users, incidents (CRUD, assign, state machine, escalate), comments, audit, error model | Unit + Testcontainers integration tests pass |
| M2 | Frontend MVP: login, incident list (search/filter/paginate), detail, create, actions, admin users | Builds, unit tests pass, works against the real API |
| M3 | Real-time (STOMP + Redis fan-out), notifications, SLA scanner and auto-escalation, analytics + cache, custom metrics | Integration tests cover events and the scanner |
| M4 | Docker images, docker-compose, GitHub Actions CI/CD, Playwright E2E | `docker compose up` works from a clean clone. CI green |
| M5 | Benchmarks, screenshots, README, deployment, study guide | Numbers reproduced by a script in the repo |

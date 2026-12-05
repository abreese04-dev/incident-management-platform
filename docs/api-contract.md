# API Contract (v1)

This is the source of truth for the backend and the frontend. Change it before you change either side.
The live OpenAPI spec is served at `/swagger-ui.html` and `/v3/api-docs`.

## Conventions

- Base path `/api`. JSON only. Timestamps are ISO-8601 UTC strings (`2026-12-05T14:03:00Z`). IDs are numbers.
- Auth: `Authorization: Bearer <accessToken>` on every endpoint except `POST /api/auth/{login,register,refresh,logout}`.
- Enum values:
  - `Role`: `ADMIN | AGENT | REQUESTER`. "Staff" means ADMIN or AGENT.
  - `Status`: `OPEN | IN_PROGRESS | ON_HOLD | RESOLVED | CLOSED`
  - `Priority`: `P1 | P2 | P3 | P4` (P1 = critical)
  - `Category`: `NETWORK | HARDWARE | SOFTWARE | ACCESS | SECURITY | OTHER`
  - `SlaState` (computed): `ON_TRACK | AT_RISK | BREACHED | MET`
- Optimistic concurrency: every incident mutation carries the `version` the client last saw. A stale version returns `409` with `code: STALE_VERSION`, and the client should reload.
- Pagination: query `page` (0-based, default 0), `size` (default 20, max 100), `sort` (`field,dir`, for example `createdAt,desc`).

### Page response
```json
{ "content": [ ... ], "page": 0, "size": 20, "totalElements": 134, "totalPages": 7 }
```

### Error response (RFC 9457 `application/problem+json`)
```json
{
  "type": "about:blank", "title": "Conflict", "status": 409,
  "detail": "Incident was modified by someone else. Reload and retry.",
  "instance": "/api/incidents/42/assign",
  "code": "STALE_VERSION",
  "errors": [ { "field": "title", "message": "must not be blank" } ],
  "requestId": "6f1c..."
}
```
| status | code | when |
|---|---|---|
| 400 | `VALIDATION_FAILED` | bean validation; `errors[]` is populated |
| 400 | `BAD_REQUEST` | malformed JSON, bad enum or param |
| 401 | `UNAUTHENTICATED` | missing, invalid or expired token, or bad credentials |
| 403 | `FORBIDDEN` | authenticated but the role is not allowed |
| 404 | `NOT_FOUND` | missing, **or not visible to the caller** (requesters get 404 for other people's incidents) |
| 409 | `STALE_VERSION` | optimistic lock failure |
| 409 | `INVALID_TRANSITION` | status transition not allowed |
| 409 | `EMAIL_TAKEN` | registration or user creation with an existing email |
| 422 | `BUSINESS_RULE` | other domain rule violations (assignee is not staff or is inactive, and so on) |
| 500 | `INTERNAL_ERROR` | unexpected; never leaks a stack trace |

`requestId` echoes the `X-Request-Id` response header, which is also in every log line.

## Shared DTOs

```ts
UserRef  { id: number; fullName: string; email: string }
UserDto  { id; email; fullName; role: Role; active: boolean; createdAt }
AuthResponse { accessToken: string; tokenType: "Bearer"; expiresIn: number /*seconds*/; user: UserDto }

IncidentSummary {
  id; key: string /* "INC-42" */; title; status; priority; category;
  reporter: UserRef; assignee: UserRef | null; escalationLevel: number;
  resolutionDueAt; slaState: SlaState; slaBreached: boolean; createdAt; updatedAt; version: number
}
IncidentDto extends IncidentSummary {
  description: string; responseDueAt; firstResponseAt: string | null;
  resolvedAt: string | null; closedAt: string | null; resolutionNote: string | null
}
CommentDto      { id; incidentId; author: UserRef; body; internal: boolean; createdAt }
AuditEventDto   { id; actor: UserRef | null /* null = system */; action; entityType; entityId; details: object; createdAt }
NotificationDto { id; type: NotificationType; message; incidentId: number | null; read: boolean; createdAt }
SlaPolicyDto    { priority: Priority; responseMinutes: number; resolutionMinutes: number }
```

`slaState` (computed server-side, one definition):
- RESOLVED or CLOSED: `MET` if `!slaBreached && resolvedAt <= resolutionDueAt`, else `BREACHED`
- otherwise: `BREACHED` if `slaBreached` or `now > resolutionDueAt`; `AT_RISK` if less than 25% of the resolution window (`createdAt` to `resolutionDueAt`) remains; else `ON_TRACK`

## Auth `/api/auth`

| Method | Path | Body | Response |
|---|---|---|---|
| POST | `/register` | `{email, password (8-72 chars), fullName}` | 201 `UserDto` (role is always REQUESTER) |
| POST | `/login` | `{email, password}` | 200 `AuthResponse` + `Set-Cookie: ims_refresh=...` |
| POST | `/refresh` | none (uses the `ims_refresh` cookie) | 200 `AuthResponse` + rotated cookie; 401 if invalid, expired or reused |
| POST | `/logout` | none | 204, revokes the refresh token family and clears the cookie |
| GET | `/me` | none | 200 `UserDto` |

- Access token: JWT HS256 with a 15-minute TTL. Claims: `sub` (user id), `email`, `name`, `role`.
- Refresh token: opaque random 256-bit value with a 7-day TTL in an `HttpOnly; SameSite=Strict; Path=/api/auth` cookie (`Secure` when `ims.auth.cookie-secure=true`). Only its SHA-256 hash is stored. It rotates on each use. Reusing a revoked token revokes its whole family.
- Inactive users cannot log in or refresh (401).

## Users `/api/users`

| Method | Path | Who | Notes |
|---|---|---|---|
| GET | `/api/users?role=&q=&active=&page=&size=` | staff | `q` matches name or email; used for the assignee picker. Returns `Page<UserDto>` |
| POST | `/api/users` | ADMIN | `{email, password, fullName, role}` → 201 `UserDto` |
| PATCH | `/api/users/{id}` | ADMIN | `{fullName?, role?, active?}` → 200 `UserDto`. An admin cannot deactivate or demote themselves (422) |

## Incidents `/api/incidents`

| Method | Path | Who | Body / params | Response |
|---|---|---|---|---|
| POST | `/api/incidents` | any | `{title (3-200), description (1-10000), priority, category}` | 201 `IncidentDto` |
| GET | `/api/incidents` | any | `q, status (repeatable), priority (repeatable), category, assigneeId, reporterId, unassigned=true, breached=true, mine=true (staff: assigned to caller), page, size, sort` | 200 `Page<IncidentSummary>` |
| GET | `/api/incidents/{id}` | any* | | 200 `IncidentDto` |
| PATCH | `/api/incidents/{id}` | staff | `{version, title?, description?, priority?, category?}` | 200 `IncidentDto` |
| POST | `/api/incidents/{id}/assign` | staff | `{version, assigneeId: number \| null}` | 200 `IncidentDto` |
| POST | `/api/incidents/{id}/transition` | staff; reporter (limited) | `{version, targetStatus, resolutionNote?}` | 200 `IncidentDto` |
| POST | `/api/incidents/{id}/escalate` | staff | `{version, reason (1-500)}` | 200 `IncidentDto` |
| GET | `/api/incidents/{id}/comments` | any* | | 200 `CommentDto[]` (oldest first; requesters never see `internal`) |
| POST | `/api/incidents/{id}/comments` | any* | `{body (1-5000), internal: boolean}` | 201 `CommentDto` (requesters cannot post internal: 403) |
| GET | `/api/incidents/{id}/history` | staff | | 200 `AuditEventDto[]` for this incident, newest first |

\* Requesters can only see their own incidents. Anything else returns 404. For requesters, `GET /api/incidents` is always restricted to `reporterId = self`.

**Sort fields allowed:** `createdAt, updatedAt, priority, status, resolutionDueAt`. Anything else returns 400.

**Search:** `q` does a case-insensitive substring match on title OR description. `%`, `_` and `\` are escaped, so user input is never a pattern.

**Rules**
- Creation: `status=OPEN`. `responseDueAt` and `resolutionDueAt` are set to `createdAt` plus the SLA policy for the priority.
- Priority change (PATCH): the due dates are recalculated from the original `createdAt`.
- Assign: the assignee must be an active ADMIN or AGENT, otherwise 422. Passing `null` unassigns.
- First response: `firstResponseAt` is set the first time a staff member who is not the reporter posts a public comment or moves the incident to IN_PROGRESS.
- Escalate: `escalationLevel += 1`. Priority goes up one level (P4→P3→P2→P1) unless it is already P1, and the due dates are recalculated. All admins and the assignee are notified.

**Status machine**
```
OPEN        -> IN_PROGRESS | CLOSED (cancel; staff only)
IN_PROGRESS -> ON_HOLD | RESOLVED
ON_HOLD     -> IN_PROGRESS
RESOLVED    -> CLOSED | IN_PROGRESS (reopen)
CLOSED      -> (terminal)
```
- `RESOLVED` requires a non-blank `resolutionNote` (otherwise 400 `VALIDATION_FAILED`) and sets `resolvedAt`. Reopening clears `resolvedAt` and `resolutionNote`.
- `CLOSED` sets `closedAt`.
- The reporter (any role) may move their **own** incident RESOLVED → CLOSED (confirm) or RESOLVED → IN_PROGRESS (reopen). Every other transition needs staff.
- An invalid transition returns 409 `INVALID_TRANSITION`.

## Notifications `/api/notifications` (caller's own)

| Method | Path | Response |
|---|---|---|
| GET | `/api/notifications?unreadOnly=&page=&size=` | `Page<NotificationDto>` newest first |
| GET | `/api/notifications/unread-count` | `{ "count": 3 }` |
| POST | `/api/notifications/{id}/read` | 204 |
| POST | `/api/notifications/read-all` | 204 |

`NotificationType`: `ASSIGNED | STATUS_CHANGED | COMMENT_ADDED | ESCALATED | SLA_BREACHED`

Who gets notified (never the actor themselves; only active users; each user at most once per event):
- assigned: the new assignee
- status changed: the reporter
- public comment: the reporter and the assignee (internal notes notify nobody)
- escalated or SLA breached: the assignee and all active admins (an SLA breach has no actor, so nobody is excluded)

Notifications are written in the same transaction as the incident change. `POST /{id}/read` is idempotent, and another user's id is `404 NOT_FOUND`. The list is always newest first (a `sort` parameter is ignored). Example messages: `INC-42 was assigned to you by Alex Rivera`, `INC-42 was moved to in progress by Alex Rivera`, `Alex Rivera commented on INC-42`, `INC-42 was escalated to P2 by Alex Rivera`, `INC-42 (P1) breached its SLA`.

## Analytics, SLA, audit

| Method | Path | Who | Response |
|---|---|---|---|
| GET | `/api/analytics/summary?days=30` (1-365) | staff | `AnalyticsSummary`, cached about 30s |
| GET | `/api/sla-policies` | staff | `SlaPolicyDto[]` ordered P1..P4 |
| PUT | `/api/sla-policies/{priority}` | ADMIN | `{responseMinutes, resolutionMinutes}` → `SlaPolicyDto` (applies to new incidents and priority changes) |
| GET | `/api/audit?entityType=&entityId=&actorId=&action=&from=&to=&page=&size=` | ADMIN | `Page<AuditEventDto>` newest first |

```ts
AnalyticsSummary {
  windowDays: number; generatedAt: string;
  openIncidents: number;           // status in OPEN, IN_PROGRESS, ON_HOLD
  unassignedIncidents: number;     // open and assignee null
  breachedOpenIncidents: number;   // open and (slaBreached or now > resolutionDueAt)
  createdInWindow: number; resolvedInWindow: number;
  slaCompliancePercent: number | null;      // resolved in window with resolvedAt <= resolutionDueAt and not breached, as a % of resolved in window
  meanTimeToResolveMinutes: number | null;  // resolved in window
  meanTimeToRespondMinutes: number | null;  // created in window with firstResponseAt set
  byStatus:   Record<Status, number>;       // all incidents, every key present
  byPriority: Record<Priority, number>;     // open incidents, every key present
  byCategory: Record<Category, number>;     // created in window, every key present
  dailyVolume: { date: string /*YYYY-MM-DD UTC*/; created: number; resolved: number }[]; // zero-filled, oldest first
  agentWorkload: { agent: UserRef; open: number }[];  // active staff, open assigned count desc
}
```

The window is the last `days` UTC calendar days **including today**, starting at 00:00 UTC of the first day, so `dailyVolume` has exactly `days` entries and its sums equal `createdInWindow` / `resolvedInWindow`. `resolvedInWindow` counts incidents whose current `resolvedAt` is in the window (reopening clears it). Percentages and means are rounded to one decimal and are `null` when there is nothing to average. `days` outside 1-365 is `400 VALIDATION_FAILED` with `errors[0].field = "days"`; a non-numeric value is `400 BAD_REQUEST`. A requester gets `403` before the parameter is looked at.

`INCIDENT_SLA_BREACHED` audit rows have `actor: null` and `details: {"breach": "RESPONSE" | "RESOLUTION", "dueAt": "<the missed deadline>"}`. A missed resolution deadline is reported as `RESOLUTION` even when the response deadline was missed too.

Audit `action` values: `USER_REGISTERED, USER_CREATED, USER_UPDATED, INCIDENT_CREATED, INCIDENT_UPDATED, INCIDENT_ASSIGNED, INCIDENT_STATUS_CHANGED, INCIDENT_ESCALATED, INCIDENT_SLA_BREACHED, COMMENT_ADDED, SLA_POLICY_UPDATED`. `entityType`: `USER, INCIDENT, SLA_POLICY` (SLA_POLICY uses entityId 1-4 for P1-P4). `details` holds the change, for example `{"from":"OPEN","to":"IN_PROGRESS"}` or `{"changes":{"priority":["P3","P2"]}}`.

## Real-time (WebSocket + STOMP)

- Endpoint: `/ws` (native WebSocket, no SockJS). The STOMP `CONNECT` frame must carry the header `Authorization: Bearer <accessToken>`. Without it the connection is rejected.
- `/topic/incidents`: staff only (SUBSCRIBE is rejected for requesters). Receives an `IncidentEvent` for every committed incident change.
- `/user/queue/notifications`: per user. Receives a `NotificationDto` as each notification is created.
- Events are published **after the database transaction commits** and are relayed through Redis pub/sub, so every backend instance delivers them to its own connected clients.
- Every other SUBSCRIBE destination is denied, and clients may not SEND at all (there are no application destinations). Any rejection (missing or invalid token at CONNECT, forbidden SUBSCRIBE, any SEND) is answered with a STOMP `ERROR` frame (`message` header explains why) and the server then closes the WebSocket.
- The token is only checked at CONNECT. A socket that outlives the 15 minute access token keeps working; reconnect with a fresh token (see lessons-learned).
- The server sends STOMP heartbeats every 10 s (and expects them every 10 s), so idle proxies do not cut quiet sockets.
- Handshake origins: same-origin always, plus the patterns in `ims.websocket.allowed-origin-patterns` (default `http://localhost:4200`). A reverse proxy must forward the original `Host` header so the same-origin check sees the public host.
- Delivery is at-most-once (Redis pub/sub). Notifications are persisted, so clients reconcile with `GET /api/notifications` after a reconnect.

```ts
IncidentEvent {
  type: "CREATED" | "UPDATED" | "ASSIGNED" | "STATUS_CHANGED" | "ESCALATED" | "COMMENTED" | "SLA_BREACHED";
  incidentId: number; key: string; status: Status; priority: Priority;
  assigneeId: number | null; version: number; actorId: number | null; occurredAt: string;
}
```

## Operations

- Actuator runs on the **management port 8081**, which is not routed by the public proxy: `/actuator/health`, `/actuator/health/{liveness,readiness}`, `/actuator/prometheus`, `/actuator/info`, `/actuator/metrics`.
- Custom metrics: `ims.incidents.created{priority}`, `ims.incidents.resolved{priority}`, `ims.incidents.resolution.time{priority}` (timer), `ims.sla.breaches{priority}`, `ims.auth.login{outcome=success|failure}`, `ims.websocket.sessions` (gauge, open STOMP sessions on this instance). Every metric carries the common tags `application` and `instance` (`ims.instance-id`, env `IMS_INSTANCE_ID`, default `local`). `http.server.requests` publishes histogram buckets (`http_server_requests_seconds_bucket`).
- The Redis cache can be switched off for benchmarks with `spring.cache.type=none` (env `SPRING_CACHE_TYPE=none`); the analytics and SLA-policy reads then go straight to Postgres.
- The SLA scanner runs every `ims.sla.scan-interval` (default 60s) unless `ims.sla.scanner-enabled=false`.

# IMS: IT Incident & Support Management Platform

[![CI](https://github.com/abreese04-dev/incident-management-platform/actions/workflows/ci.yml/badge.svg)](https://github.com/abreese04-dev/incident-management-platform/actions/workflows/ci.yml)

A full-stack service desk for IT incidents: role-based access, an incident lifecycle with SLA tracking and automatic escalation, real-time updates over WebSockets, analytics dashboards and an append-only audit log.

**Java 21 · Spring Boot 4.2 · Spring Security · PostgreSQL 17 · Redis 7 · STOMP/WebSockets · Angular 21 · TypeScript · Docker · GitHub Actions · Terraform (AWS) · JUnit 5 · Testcontainers · Playwright**

![Dashboard](docs/screenshots/dashboard.png)

| Incident queue (URL-synced filters, live SLA countdowns) | Incident detail (state machine actions, internal notes) |
|---|---|
| ![Incident list](docs/screenshots/incident-list.png) | ![Incident detail](docs/screenshots/incident-detail.png) |

| Admin: users & roles | Mobile |
|---|---|
| ![Admin users](docs/screenshots/admin-users.png) | <img src="docs/screenshots/incident-list-mobile.png" width="260" alt="Mobile incident list"> |

## Features

- **Authentication & RBAC.** There are three roles: Requester, Agent and Admin.
  - JWT access tokens (15 min) are kept in memory only.
  - The refresh token rotates on every use and lives in an `HttpOnly; SameSite=Strict` cookie. Reusing an old token is detected and revokes the session family.
  - Requesters only ever see their own incidents (404, not 403).
- **Incident lifecycle.** Create, assign, prioritise, escalate and resolve incidents through an explicit state machine (`OPEN → IN_PROGRESS ⇄ ON_HOLD → RESOLVED → CLOSED`, with reopen and confirm-close for the reporter).
  - Optimistic locking: a stale edit gets **409 STALE_VERSION** instead of a silent lost update.
- **SLA tracking.** Response and resolution deadlines come from per-priority policies (editable by admins).
  - A scheduled scanner flags breaches, auto-escalates and notifies. It is safe with N instances via a Postgres advisory lock.
- **Real-time.** STOMP over WebSocket, authenticated at CONNECT, with subscriptions authorised per role.
  - Events are published **after commit** and fanned out through Redis pub/sub, so every API instance pushes to its own clients.
  - Notifications are persisted, so a missed push is never lost.
- **Search, filtering, pagination.** Case-insensitive substring search is backed by `pg_trgm` GIN indexes. Multi-value filters, whitelisted sorting and pagination are all synced to the URL.
- **Analytics.** Volume trends, SLA compliance, MTTR/MTTA and agent workload come from aggregate SQL, cached in Redis for 30s.
- **Audit log.** Every mutation writes an audit row **in the same transaction**. A database trigger makes the table append-only.
- **Operations.**
  - RFC 9457 problem responses with request-id correlation, and structured JSON logs.
  - Micrometer metrics on an internal port, with a provisioned Prometheus + Grafana dashboard.
  - A Redis outage degrades the cache instead of failing requests.

## Architecture

```mermaid
flowchart LR
  SPA[Angular SPA<br/>signals stores · STOMP client] -- "HTTPS /api · WSS /ws" --> NGX[nginx<br/>static · reverse proxy · rate limit · CSP]
  NGX --> A1[API instance 1]
  NGX --> A2[API instance 2]
  subgraph API["Spring Boot (stateless)"]
    A1
    A2
  end
  A1 & A2 -- "JPA · Flyway · advisory lock" --> PG[(PostgreSQL 17)]
  A1 & A2 -- "cache · pub/sub ims:events" --> RD[(Redis 7)]
  PROM[Prometheus/Grafana] -. ":8081/actuator/prometheus" .-> A1 & A2
```

**Write path.** One `@Transactional` service method validates, checks the version, mutates, writes audit and notification rows, and publishes a domain event. An `AFTER_COMMIT` listener sends it to Redis. Every instance relays it to its local STOMP sessions. If the transaction rolls back, nothing is pushed.

It's a modular monolith packaged by feature (`auth`, `incident`, `sla`, `realtime`, `analytics`, …). More detail:
- [docs/architecture.md](docs/architecture.md): diagrams and 19 ADRs with tradeoffs.
- [docs/api-contract.md](docs/api-contract.md): REST and WebSocket contract. The live OpenAPI is at `/swagger-ui.html`.
- [docs/security.md](docs/security.md): threat model and the security review with its fixes.
- [docs/lessons-learned.md](docs/lessons-learned.md): real bugs found during development.

## Design tradeoffs (selected)

| Decision | Why | Cost |
|---|---|---|
| Modular monolith | One bounded context. No distributed transactions. Simple ops | Can't scale features independently (package boundaries keep a split possible) |
| Stateless JWT + rotating refresh cookie | Horizontal scaling. The refresh token can't be read by JS | Revocation lags up to 15 min for non-admin actions. Admin actions re-check the DB |
| Optimistic locking with client version | Concurrent agents get a visible conflict, never a lost update | The client must handle 409 by reloading |
| After-commit Redis pub/sub for real-time | No phantom events on rollback. Multi-instance fan-out without a broker | At-most-once push; mitigated by persisted notifications. Outbox + Kafka is the upgrade path |
| 30s TTL cache for analytics (not evict-on-write) | Under write load evict-on-write would never hit. Measured at 124x throughput | The dashboard can be up to 30s stale |
| `pg_trgm` instead of Elasticsearch | Indexed substring search with zero extra infrastructure | No relevance ranking |
| Signals stores instead of NgRx | Native Angular reactivity, much less boilerplate | No Redux devtools |
| Single EC2 host + Compose for the demo (not ECS/RDS) | About $21/month instead of about $80. Same topology as CI E2E | No managed HA. The app is already stateless, so moving to ECS/RDS changes only the infrastructure |

## Quality

| | |
|---|---|
| Backend unit tests (JUnit 5, Mockito, AssertJ) | **224**, no Spring context, deterministic `Clock` |
| Backend integration tests (Testcontainers: real PostgreSQL 17 + Redis 7, MockMvc, real STOMP client) | **157** |
| Backend coverage (JaCoCo, unit + IT merged) | **98% line, 89% branch** (1,706 of 1,741 executable lines) |
| Frontend unit tests (Vitest) | **135** |
| End-to-end (Playwright vs the full compose stack with 2 API instances) | **31**, including cross-instance real-time push and stale-version conflicts |

All of these run in CI on every push (`.github/workflows/ci.yml`).

**Measured performance** (100k incidents, one laptop; full method and caveats in [docs/benchmarks.md](docs/benchmarks.md)):
- **Search:** 6.8 ms with trigram GIN indexes vs 87 ms by sequential scan (selective term), about 13x faster.
- **Analytics:** 3,624 req/s at p50 4.3 ms with the Redis cache, vs 29 req/s at p50 650 ms without, about 124x the throughput.
- **Mixed load:** 295 req/s with 0% errors at 50 concurrent users (reads plus writes) through nginx to 2 instances.

## Run it locally

Requirements: Docker with Compose v2.

```bash
docker compose up -d --build --wait
# open http://localhost:8088
```

Demo accounts (password `Demo123!`): `admin@ims.dev`, `alex.agent@ims.dev`, `riley@ims.dev` (requester). The login page has one-click buttons. About 250 realistic incidents are seeded.

| URL | |
|---|---|
| http://localhost:8088 | App (nginx → 2 API instances) |
| http://localhost:8088/swagger-ui.html | OpenAPI docs |
| http://localhost:8081/actuator/prometheus | Metrics (api-1 management port) |
| `docker compose --profile observability up -d` | Prometheus :9090 and Grafana :3000 (dashboard "IMS Overview") |

**Developing without containers for the apps:**
```bash
docker compose up -d postgres redis
cd backend && ./mvnw spring-boot:run -Dspring-boot.run.profiles=dev,demo   # :8080
cd frontend && npm ci && npm start                                         # :4200, proxies /api and /ws
```

**Tests:**
```bash
cd backend && ./mvnw verify                 # unit + Testcontainers ITs (needs Docker) + JaCoCo report
cd frontend && npm test && npm run build
cd e2e && npm ci && npx playwright install chromium && npx playwright test   # needs the compose stack
bash scripts/benchmark/run.sh 100000        # benchmarks (Linux/WSL, stack running)
```

## CI/CD and deployment

- **CI** (`ci.yml`): backend `verify` (Testcontainers on the runner) → frontend tests and build → Playwright against `docker compose up` → on `main`, images published to GHCR tagged with the commit SHA.
- **CD** (`deploy.yml`): after a green CI run on `main`, it deploys that exact SHA to AWS:
  - GitHub OIDC is used to assume a narrowly scoped IAM role, so there are no stored AWS keys.
  - It then runs `infra/aws/deploy.sh` on the EC2 host via SSM Run Command, so there's no SSH.
  - Finally it smoke-tests the deployment.
- **Infrastructure** (`infra/aws/terraform`):
  - VPC and a security group allowing 80/443 only.
  - EC2 with IMDSv2 and an encrypted gp3 volume, plus daily snapshots via Data Lifecycle Manager.
  - Secrets generated into SSM SecureString.
  - Caddy for automatic TLS.

> The AWS deployment is fully scripted and validated (`terraform validate`, compose config, shellcheck) but **not currently live**. See [infra/aws/README.md](infra/aws/README.md) for the go-live steps.

## Project layout

```
backend/    Spring Boot API (package-by-feature), Flyway migrations, unit + IT tests
frontend/   Angular SPA: core (auth, api, realtime), shared components, features
e2e/        Playwright suite + README screenshot generator
infra/      nginx edge config, frontend image, Prometheus/Grafana, AWS (Terraform, prod compose, deploy script)
scripts/    benchmark harness (k6, SQL), WSL helper
docs/       architecture/ADRs, API contract, security, benchmarks, lessons learned, interview guide
```

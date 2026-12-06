# Resume bullets

Every bullet describes implemented, tested functionality. Every number comes from a file in this repo: test counts from the build output, performance from `docs/benchmarks.md` (a single laptop, so always say "benchmarked", never "in production"). Pick 3-5 per application and mirror the job posting's wording.

## Project heading

**IT Incident & Support Management Platform** | Java 21, Spring Boot, Angular, TypeScript, PostgreSQL, Redis, WebSockets, Docker, AWS, GitHub Actions | github.com/abreese04-dev/incident-management-platform

## Bullets

**Full-stack / overview**
- Built a full-stack IT incident management platform with **Java 21/Spring Boot** REST APIs and an **Angular/TypeScript** SPA, featuring role-based access control, SLA tracking, automatic escalation, real-time updates and analytics dashboards.
- Designed a **modular monolith** with 19 documented architecture decision records, an OpenAPI-documented REST contract, and **Flyway** migrations on **PostgreSQL**.

**Backend / distributed systems**
- Implemented real-time incident updates and notifications with **WebSockets (STOMP)**, publishing events only **after database commit** and fanning them out across API instances via **Redis pub/sub**. Verified with end-to-end tests across 2 load-balanced instances.
- Prevented lost updates between concurrent agents using **optimistic locking** (JPA `@Version` + client version → HTTP 409). Enforced the incident lifecycle with an explicit, unit-tested **state machine**.
- Built an SLA breach scanner that runs safely across multiple instances using **PostgreSQL advisory locks**, auto-escalating and notifying within the same transaction as the audit trail.
- Cut analytics dashboard latency from **650 ms to 4.3 ms (p50)** and raised throughput **124x** (29 → 3,624 req/s) with a **Redis** cache, benchmarked with **k6** on 100k records.
- Made substring search **13x faster** (87 ms → 6.8 ms on 100k rows) with **pg_trgm GIN indexes**, validated with `EXPLAIN ANALYZE`. Added composite and partial indexes for list, queue and SLA-scan queries.

**Security**
- Secured the API with **Spring Security** and stateless **JWT** access tokens plus rotating, HttpOnly-cookie refresh tokens with **reuse detection**. Prevented IDOR by scoping requester queries server-side and returning 404 for out-of-scope resources.
- Ran a structured security review and fixed **1 high and 6 medium** findings, including privilege self-restoration, a refresh-token race and fail-open secret configuration, each with a regression test.
- Added an append-only **audit log** written in the same transaction as every change and enforced by a **database trigger**. Used RFC 9457 error responses with request-ID correlation, and nginx rate limiting with a strict CSP.

**Testing / quality**
- Wrote **547 automated tests**: 224 JUnit/Mockito unit tests, 157 **Testcontainers** integration tests against real PostgreSQL and Redis, 135 Vitest frontend tests and 31 **Playwright** end-to-end tests covering RBAC, concurrency conflicts and cross-instance real-time delivery.

**Frontend**
- Developed a responsive **Angular** SPA with **signals-based state management**, reusable components (accessible SVG charts, SLA countdown chips, data tables), URL-synced search, filter and pagination, and a single-flight token-refresh HTTP interceptor.

**DevOps / cloud**
- Containerized the stack with multi-stage, non-root **Docker** images and **Docker Compose**. Built a **GitHub Actions** CI/CD pipeline running unit, integration and E2E tests and publishing commit-tagged images to GHCR.
- Provisioned AWS infrastructure as code with **Terraform** (VPC, EC2, IAM, SSM Parameter Store, EBS snapshots). Deployments use **GitHub OIDC** and SSM Run Command, with no SSH access or stored cloud credentials.
- Instrumented the API with **Micrometer/Prometheus** metrics (custom SLA, login and WebSocket metrics), structured JSON logging and a provisioned **Grafana** dashboard.

## Wording guardrails
- AWS: write "Provisioned AWS infrastructure as code…" or "Designed AWS deployment…". Don't write "deployed to AWS serving users" unless you actually go live.
- Performance: "benchmarked" or "measured", with the dataset size. Don't write "in production".
- Test counts change as the code changes. Re-check `./mvnw verify`, `npm test` and `npx playwright test` before updating the resume.

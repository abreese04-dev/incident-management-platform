# IMS: IT Incident & Support Management Platform

A portfolio-grade full-stack app built with Spring Boot 4 (Java 21), Angular 22, PostgreSQL 17, Redis 7, STOMP WebSockets, Docker and GitHub Actions.

## Source of truth
- `docs/api-contract.md`: REST + WebSocket contract. **Update it first** when changing an API.
- `docs/architecture.md`: architecture, ADR table, milestones.
- `backend/src/main/resources/db/migration`: schema (Flyway). Never edit an applied migration; add `V{n+1}__*.sql`.
- `docs/lessons-learned.md`: append non-obvious gotchas here.

## Layout
- `backend/`: Spring Boot, package-by-feature under `com.ims.*` (auth, user, incident, comment, sla, audit, notification, analytics, realtime, common).
- `frontend/`: Angular standalone app with signals-based stores and Angular Material.
- `e2e/`: Playwright tests against the docker-compose stack.
- `infra/`: deployment assets. `docker-compose.yml` at the root runs the full stack.

## Commands
Docker is available **only inside WSL** (`wsl -d Ubuntu`), not from Windows. Run anything that needs Docker (Testcontainers, compose) in WSL:
```
wsl -d Ubuntu -- bash -lc 'cd "$(wslpath "C:/path/to/repo")/backend && ./mvnw -B verify'
wsl -d Ubuntu -- bash -lc 'cd "$(wslpath "C:/path/to/repo")" && docker compose up -d --build --wait'
```
- Backend unit tests only (no Docker): `cd backend && ./mvnw -B test -Dtest='*Test'` (integration tests are named `*IT` and run in `verify` via failsafe)
- Frontend: `cd frontend && npm ci && npm test && npm run build`
- E2E: `cd e2e && npx playwright test` (expects the stack on http://localhost:8088)

## Conventions
- Java: records for DTOs, constructor injection, no Lombok, `@Transactional` on service methods only, and controllers stay thin.
- Errors: throw `ApiException` subclasses. `GlobalExceptionHandler` maps them to ProblemDetail with a `code`.
- Every incident mutation: check the version, write audit in the same transaction, and publish the domain event (delivered after commit).
- Tests: `*Test` = unit (Mockito, no Spring context where possible). `*IT` = Testcontainers + MockMvc against real Postgres/Redis.
- Frontend: standalone components, `inject()`, signals for state, OnPush, no NgRx. Reusable UI lives in `frontend/src/app/shared`.
- No new dependency without a reason written in the PR or commit message.

## Integrity rules (portfolio)
- Never fabricate metrics, test counts or features. `docs/benchmarks.md` numbers must come from `scripts/benchmark*` runs, with machine specs.
- The README and resume bullets only describe what is implemented and verified.

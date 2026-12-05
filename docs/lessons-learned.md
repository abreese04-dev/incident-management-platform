# Lessons learned

Non-obvious problems hit during development and how they were resolved. Newest last.

- **Docker 29 needs Docker API >= 1.44.** Older Testcontainers (docker-java pinned to API 1.32) fails with "client version 1.32 is too old". Spring Boot 4.2 manages Testcontainers 2.x, which negotiates correctly.
- **Docker only inside WSL on the dev machine.** Testcontainers tests and compose run via `wsl -d Ubuntu -- bash -lc ...`. Ports published by containers in WSL2 are reachable from Windows `localhost`.
- **Trigram index must match the query expression.** The search does `lower(title) LIKE ...`, so the GIN index is on `lower(title) gin_trgm_ops`. An index on plain `title` is ignored.
- **nginx `add_header` is not inherited if a location defines its own.** Setting `Cache-Control` via `add_header` in a location silently dropped the server-level CSP and other security headers. Use `expires` in locations instead.
- **nginx `^~` prefix locations skip regex locations.** A regex `location` for login rate limiting never matched under `location ^~ /api/`. Fixed with a `map` that produces an empty limit key (meaning not limited) for every other URI.

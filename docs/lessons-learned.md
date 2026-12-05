# Lessons learned

Non-obvious problems hit during development and how they were resolved. Newest last.

- **Docker 29 needs Docker API >= 1.44.** Older Testcontainers (docker-java pinned to API 1.32) fails with "client version 1.32 is too old". Spring Boot 4.2 manages Testcontainers 2.x, which negotiates correctly.
- **Docker only inside WSL on the dev machine.** Testcontainers tests and compose run via `wsl -d Ubuntu -- bash -lc ...`. Ports published by containers in WSL2 are reachable from Windows `localhost`.
- **Trigram index must match the query expression.** The search does `lower(title) LIKE ...`, so the GIN index is on `lower(title) gin_trgm_ops`. An index on plain `title` is ignored.
- **Angular CLI 22 refuses Node < 22.22.3 (or 24.15 / 26).** The dev machine had Node 22.19, so `npx @angular/cli@22 new` aborts with "requires a minimum Node.js version". The frontend was scaffolded with Angular 21 (same signals/zoneless/standalone/Vitest model). Upgrade with `ng update` once Node is >= 22.22.3; CI images (`node:22`) already satisfy it.
- **`npm install` crashes with "Cannot read properties of null (reading 'edgesOut')"** while resolving the vitest + jsdom peer set (npm 10.9). `frontend/.npmrc` sets `legacy-peer-deps=true`, so `npm ci` behaves the same locally and in CI.
- **Single-flight token refresh = `shareReplay` + `finalize`.** The in-flight refresh observable is cached on the store and cleared in `finalize`, so concurrent 401s share one `POST /api/auth/refresh` and the next burst starts a fresh one. The interceptor must skip `/api/auth/{login,register,refresh,logout}` or a failed refresh would try to refresh itself forever.
- **Interceptor order matters.** `withInterceptors([errorInterceptor, authInterceptor])`: the first one is outermost, so the global snackbar only sees errors that are left after the auth interceptor's refresh and retry (otherwise every expired token would flash an error toast).
- **STOMP reconnects need a fresh token.** The CONNECT header is only checked at connect time, but the 15 min access token expires while the socket stays open, so the next reconnect would be rejected. `beforeConnect` is async and calls `AuthStore.ensureFreshToken()`, which refreshes when the token is within 30s of expiry. stompjs has a fixed `reconnectDelay`, so backoff is done by mutating `client.reconnectDelay` in `onWebSocketClose`.
- **`MatTable` row variables are `any`.** `let i` in `*matCellDef` makes `categoryLabel[i.category]` a TS7053 error under strict templates; use a typed helper method instead of indexing a Record in the template.
- **Zoneless tests need `detectChanges()` after router navigation** before an `effect()` that reads route params runs; otherwise `HttpTestingController.expectOne` finds nothing.
- **Material Icons are loaded from Google Fonts at runtime**, and `optimization.fonts.inline` is disabled in `angular.json` so `ng build` never needs network access. Self-host the font if the demo must work offline.

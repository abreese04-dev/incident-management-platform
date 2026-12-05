import { expect, request, test as setup } from '@playwright/test';
import { mkdirSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { AUTH_DIR, AuthResult, TOKENS_FILE, baseURL, loginRequest } from '../support/api';
import { ROLE_NAMES, RoleName, USERS } from '../support/users';

/**
 * Logs in once per demo user. For each one it writes:
 *  - `.auth/<role>.json`: Playwright storageState holding the HttpOnly `ims_refresh` cookie, and
 *  - `.auth/tokens.json`: the access tokens, used by the API helpers for test data set-up.
 *
 * The browser specs use the access tokens (see support/fixtures.ts), not the state files. The refresh token
 * rotates on every use and the backend revokes the whole token family if a rotated token is presented
 * again (reuse detection), so one storageState file restores a session exactly once. The state files are
 * kept for ad-hoc use (for example `npx playwright codegen --load-storage=.auth/alex.json`), and
 * auth.spec.ts covers the one-shot restore.
 */
setup('log in once per role', async () => {
  mkdirSync(AUTH_DIR, { recursive: true });
  const tokens: Partial<Record<RoleName, AuthResult>> = {};

  for (const role of ROLE_NAMES) {
    const api = await request.newContext({ baseURL });
    const res = await loginRequest(api, USERS[role].email);
    expect(res.status(), `login as ${role}`).toBe(200);
    tokens[role] = (await res.json()) as AuthResult;
    await api.storageState({ path: join(AUTH_DIR, `${role}.json`) });
    await api.dispose();
  }

  writeFileSync(TOKENS_FILE, JSON.stringify(tokens, null, 2));
});

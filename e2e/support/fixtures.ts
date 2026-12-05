import { BrowserContext, Page, test as base } from '@playwright/test';
import { tokenFor } from './api';
import { gotoAuthed } from './ui';
import { RoleName } from './users';

export interface Session {
  page: Page;
  context: BrowserContext;
}

export interface SessionOptions {
  viewport?: { width: number; height: number };
  /** Navigate here once the session is in place. Defaults to nothing (about:blank). */
  goto?: string;
}

interface Fixtures {
  /**
   * Opens a new browser context that is signed in as `role` without touching the login endpoint.
   *
   * Why not storageState or a login per test: the refresh cookie rotates on every use and the backend revokes
   * the whole token family when a rotated token is presented again, so one storageState file restores a
   * session exactly once; and nginx allows only 30 logins a minute per IP, which a suite with dozens of
   * browser contexts would exceed. Instead, the setup project logs in once per role and this fixture answers
   * the SPA's refresh-on-load call (POST /api/auth/refresh) with that role's real access token. Everything
   * after that is genuine: the SPA sends the real JWT to the real API, and the backend authorises it.
   * Real login, cookie refresh and logout are covered separately in auth.spec.ts.
   */
  openSession: (role: RoleName, options?: SessionOptions) => Promise<Session>;
}

/** Seconds until the JWT's `exp` claim, never less than 60 so the SPA does not refresh in a loop. */
function secondsLeft(jwt: string): number {
  const payload = JSON.parse(Buffer.from(jwt.split('.')[1], 'base64url').toString('utf8')) as { exp: number };
  return Math.max(60, payload.exp - Math.floor(Date.now() / 1000));
}

export const test = base.extend<Fixtures>({
  openSession: async ({ browser }, use) => {
    const contexts: BrowserContext[] = [];
    await use(async (role, options = {}) => {
      const context = await browser.newContext(options.viewport ? { viewport: options.viewport } : {});
      contexts.push(context);
      const { accessToken, user } = tokenFor(role);
      await context.route('**/api/auth/refresh', (route) =>
        route.fulfill({
          json: { accessToken, tokenType: 'Bearer', expiresIn: secondsLeft(accessToken), user },
        }),
      );
      const page = await context.newPage();
      if (options.goto) await gotoAuthed(page, options.goto);
      return { page, context };
    });
    await Promise.all(contexts.map((c) => c.close()));
  },
});

export { expect } from '@playwright/test';

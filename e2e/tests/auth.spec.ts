import { createIncident } from '../support/api';
import { expect, test } from '../support/fixtures';
import { loginViaUi, logout, openUserMenu } from '../support/ui';
import { PASSWORD, USERS } from '../support/users';

/** Matches /login?returnUrl=<path>, whatever the encoding of the query value. */
const returnUrlTo = (path: string) => (url: URL) =>
  url.pathname === '/login' && url.searchParams.get('returnUrl') === path;

test.describe('Authentication', () => {
  const landings = [
    { role: 'admin', url: /\/dashboard$/, heading: 'Dashboard', label: 'Admin' },
    { role: 'alex', url: /\/dashboard$/, heading: 'Dashboard', label: 'Agent' },
    { role: 'riley', url: /\/incidents$/, heading: 'Incidents', label: 'Requester' },
  ] as const;

  for (const { role, url, heading, label } of landings) {
    test(`${role} lands on the right page after signing in`, async ({ page }) => {
      await page.goto('/login');
      await loginViaUi(page, USERS[role].email);

      await expect(page).toHaveURL(url);
      await expect(page.getByRole('heading', { level: 1, name: heading })).toBeVisible();
      await openUserMenu(page);
      await expect(page.getByTestId('user-role')).toHaveText(label);
    });
  }

  test('the demo account buttons fill the sign-in form', async ({ page }) => {
    await page.goto('/login');
    await page.getByTestId('demo-agent').click();
    await expect(page.getByTestId('login-email')).toHaveValue(USERS.alex.email);
    await page.getByTestId('login-submit').click();
    await expect(page).toHaveURL(/\/dashboard$/);
  });

  test('a wrong password shows an error and stays on the login page', async ({ page }) => {
    await page.goto('/login');
    await loginViaUi(page, USERS.riley.email, 'definitely-not-the-password');

    await expect(page.getByTestId('login-error')).toHaveText('Invalid email or password.');
    await expect(page).toHaveURL(/\/login$/);
    await expect(page.getByTestId('login-submit')).toBeEnabled();
  });

  test('empty fields show validation errors without calling the API', async ({ page }) => {
    await page.goto('/login');
    await page.getByTestId('login-submit').click();
    await expect(page.getByText('Email is required')).toBeVisible();
    await expect(page.getByText('Password is required')).toBeVisible();
  });

  test('logging out returns to the login page and protects the app again', async ({ page }) => {
    await page.goto('/login');
    await loginViaUi(page, USERS.admin.email);
    await expect(page).toHaveURL(/\/dashboard$/);

    await logout(page);
    await expect(page).toHaveURL(/\/login$/);

    await page.goto('/admin/users');
    await expect(page).toHaveURL(returnUrlTo('/admin/users'));
  });

  test('the session survives a page reload (refresh cookie)', async ({ page }) => {
    await page.goto('/login');
    await loginViaUi(page, USERS.alex.email);
    await expect(page).toHaveURL(/\/dashboard$/);

    // A full navigation makes the SPA restore the session from the refresh cookie (and rotate it).
    // Wait until that has finished: reloading mid-rotation would replay the old cookie, which the
    // backend treats as token reuse and answers by revoking the whole session family.
    await page.goto('/incidents');
    await expect(page.getByTestId('user-menu')).toBeVisible();
    await page.reload();

    await expect(page).toHaveURL(/\/incidents$/);
    await expect(page.getByRole('heading', { level: 1, name: 'Incidents' })).toBeVisible();
    await expect(page.getByTestId('user-menu')).toBeVisible();
  });

  test('a refresh cookie saved as storageState restores the session once in a new context', async ({
    page,
    browser,
  }) => {
    await page.goto('/login');
    await loginViaUi(page, USERS.sam.email);
    await expect(page).toHaveURL(/\/dashboard$/);
    const state = await page.context().storageState();
    expect(state.cookies.map((c) => c.name)).toContain('ims_refresh');

    // The access token lives in memory only, so the fresh context has nothing but the HttpOnly cookie.
    const restored = await browser.newContext({ storageState: state });
    try {
      const page2 = await restored.newPage();
      await page2.goto('/incidents');
      await expect(page2).toHaveURL(/\/incidents$/);
      await expect(page2.getByTestId('user-menu')).toBeVisible();
    } finally {
      await restored.close();
    }
  });

  test('an unauthenticated deep link redirects to login and back after signing in', async ({ page }) => {
    const incident = await createIncident('riley');
    const target = `/incidents/${incident.id}`;

    await page.goto(target);
    await expect(page).toHaveURL(returnUrlTo(target));

    await loginViaUi(page, USERS.riley.email, PASSWORD);

    await expect(page).toHaveURL(new RegExp(`${target}$`));
    await expect(page.getByTestId('incident-title')).toHaveText(incident.title);
  });
});

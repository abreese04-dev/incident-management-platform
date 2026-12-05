import { Page, expect } from '@playwright/test';
import { PASSWORD } from './users';

/** Signs in through the login form. Use sparingly: login is rate limited by nginx (30/min per IP). */
export async function loginViaUi(page: Page, email: string, password = PASSWORD): Promise<void> {
  await page.getByTestId('login-email').fill(email);
  await page.getByTestId('login-password').fill(password);
  await page.getByTestId('login-submit').click();
}

/**
 * Full page navigation to an app route that needs a session, resolving once the app shell is rendered.
 *
 * Every full page load makes the SPA exchange the refresh cookie (which rotates). A second load that starts
 * before the first exchange completed replays the old cookie, and the backend answers token reuse by
 * revoking the whole session. Waiting for the shell makes consecutive loads safe.
 */
export async function gotoAuthed(page: Page, url: string): Promise<void> {
  await page.goto(url);
  await expect(page.getByTestId('user-menu')).toBeVisible();
}

/** Reloads the page and waits for the session to be restored (see gotoAuthed). */
export async function reloadAuthed(page: Page): Promise<void> {
  await page.reload();
  await expect(page.getByTestId('user-menu')).toBeVisible();
}

/** Opens the toolbar user menu. */
export async function openUserMenu(page: Page): Promise<void> {
  await page.getByTestId('user-menu').click();
  await expect(page.getByTestId('user-role')).toBeVisible();
}

export async function logout(page: Page): Promise<void> {
  await openUserMenu(page);
  await page.getByTestId('logout').click();
}

/** Selects an option in a mat-select identified by test id. */
export async function selectOption(page: Page, testId: string, optionName: string | RegExp): Promise<void> {
  await page.getByTestId(testId).click();
  await page.getByRole('option', { name: optionName }).click();
}

/** Opens the incident from the list by its title using the search box (the list is sorted by newest first). */
export async function searchIncidents(page: Page, text: string): Promise<void> {
  await page.getByTestId('filter-search').fill(text);
}

/** Snackbars containing `text`; only one is shown at a time, but a previous one may still be animating out. */
export function snackbar(page: Page, text: string | RegExp) {
  return page.locator('mat-snack-bar-container').filter({ hasText: text }).last();
}

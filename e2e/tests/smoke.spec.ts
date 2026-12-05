import { expect, test } from '../support/fixtures';

test.describe('Production build smoke checks', () => {
  test('the application stylesheet is applied and nothing is blocked by the Content-Security-Policy', async ({
    openSession,
  }) => {
    const { page } = await openSession('alex');
    const violations: string[] = [];
    page.on('console', (msg) => {
      if (/content security policy/i.test(msg.text())) violations.push(msg.text());
    });

    await page.goto('/incidents');
    await expect(page.getByTestId('user-menu')).toBeVisible();

    // nginx serves `script-src 'self'`, which blocks inline event handlers. A stylesheet that is loaded with
    // `<link media="print" onload="this.media='all'">` (Angular's critical CSS inlining) would stay
    // print-only, leaving every global style (.page, .surface-card, ...) unapplied.
    const page$ = page.locator('.page').first();
    await expect(page$).toBeVisible();
    await expect(page$).toHaveCSS('max-width', '1280px');
    await expect(page.locator('.surface-card').first()).toHaveCSS('border-top-width', '1px');
    expect(violations).toEqual([]);
  });
});

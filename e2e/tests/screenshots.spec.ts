import { Page } from '@playwright/test';
import { mkdirSync } from 'node:fs';
import { join } from 'node:path';
import { apiAs, createIncident, mutateIncident, tokenFor } from '../support/api';
import { expect, test } from '../support/fixtures';
import { gotoAuthed } from '../support/ui';

/**
 * README screenshots. Opt-in project: `npx playwright test --project=screenshots` (see playwright.config.ts).
 * Output goes to docs/screenshots/. The shots are not compared against baselines; they are regenerated on demand.
 */
const OUT_DIR = join(__dirname, '..', '..', 'docs', 'screenshots');
const DESKTOP = { width: 1440, height: 900 };
const MOBILE = { width: 390, height: 844 };

/** The functional specs create incidents titled "E2E ..."; keep them out of the README pictures. */
const TEST_PREFIX = 'E2E';

async function hideTestData(page: Page): Promise<void> {
  await page.route(
    (url) => url.pathname === '/api/incidents',
    async (route) => {
      // Ask for the largest page, drop the test data, and hand back the page size the app asked for.
      const url = new URL(route.request().url());
      const wanted = Number(url.searchParams.get('size') ?? 20);
      url.searchParams.set('size', '100');
      const response = await route.fetch({ url: url.toString() });
      const body = await response.json();
      body.content = body.content.filter((i: { title: string }) => !i.title.startsWith(TEST_PREFIX)).slice(0, wanted);
      body.size = wanted;
      await route.fulfill({ response, json: body });
    },
  );
}

/** Waits until fonts are loaded and no finite animation (ripples, route transitions) is still running. */
async function settle(page: Page): Promise<void> {
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await page.evaluate(() => document.fonts.ready);
  await page.waitForFunction(() =>
    document.getAnimations().every((a) => a.effect?.getTiming().iterations === Infinity || a.playState !== 'running'),
  );
  // Take focus rings and hover states out of the picture.
  await page.mouse.move(0, 0);
  await page.evaluate(() => (document.activeElement as HTMLElement | null)?.blur());
}

async function shoot(page: Page, name: string): Promise<void> {
  await settle(page);
  mkdirSync(OUT_DIR, { recursive: true });
  await page.screenshot({ path: join(OUT_DIR, `${name}.png`) });
}

test.describe('README screenshots', () => {
  test('login', async ({ browser }) => {
    const context = await browser.newContext({ viewport: DESKTOP });
    const page = await context.newPage();
    await page.goto('/login');
    await expect(page.getByTestId('login-submit')).toBeVisible();
    await expect(page.getByTestId('demo-admin')).toBeVisible();
    await shoot(page, 'login');
    await context.close();
  });

  test('incident list with filters', async ({ openSession }) => {
    const { page } = await openSession('alex', { viewport: DESKTOP });
    await hideTestData(page);
    await gotoAuthed(page, '/incidents?status=OPEN,IN_PROGRESS,ON_HOLD,RESOLVED');
    await expect(page.getByTestId('filter-clear')).toBeVisible();
    await expect(page.getByTestId('incident-row').first()).toBeVisible();
    await expect(page.getByLabel('Incident list')).toHaveAttribute('aria-busy', 'false');
    await shoot(page, 'incident-list');
  });

  test('incident detail with comments', async ({ openSession }) => {
    // Use an existing demo incident that already has a conversation; make one if the demo data has none.
    const api = await apiAs('alex');
    let incidentId: number | null = null;
    try {
      const list = await (await api.get('/api/incidents?size=50&sort=createdAt,desc')).json();
      for (const i of (list.content as { id: number; title: string }[]).filter((x) => !x.title.startsWith(TEST_PREFIX))) {
        const comments = (await (await api.get(`/api/incidents/${i.id}/comments`)).json()) as unknown[];
        if (comments.length >= 2) {
          incidentId = i.id;
          break;
        }
      }
    } finally {
      await api.dispose();
    }
    if (incidentId === null) {
      const inc = await createIncident('riley', {
        title: 'VPN drops every few minutes',
        description: 'The VPN disconnects every five to ten minutes since this morning, on the office Wi-Fi only.',
        priority: 'P2',
        category: 'NETWORK',
      });
      await mutateIncident('alex', `${inc.id}/assign`, { version: inc.version, assigneeId: tokenFor('alex').user.id });
      incidentId = inc.id;
      const post = async (role: 'alex' | 'riley', body: string, internal = false) => {
        const a = await apiAs(role);
        await a.post(`/api/incidents/${inc.id}/comments`, { data: { body, internal } });
        await a.dispose();
      };
      await post('alex', 'Thanks for the report. Can you tell me which access point you are connected to?');
      await post('riley', 'It is the one near the kitchen on the second floor.');
      await post('alex', 'Known issue with that access point firmware, I will check the logs.', true);
    }

    const { page } = await openSession('alex', { viewport: DESKTOP, goto: `/incidents/${incidentId}` });
    await expect(page.getByTestId('incident-title')).toBeVisible();
    await expect(page.getByTestId('comment-item').first()).toBeVisible();
    await shoot(page, 'incident-detail');
  });

  test('dashboard', async ({ openSession }) => {
    const api = await apiAs('admin');
    const analytics = await api.get('/api/analytics/summary');
    await api.dispose();
    test.skip(!analytics.ok(), `/api/analytics/summary returned ${analytics.status()} (needs the M3 analytics backend)`);

    const { page } = await openSession('admin', { viewport: DESKTOP, goto: '/dashboard' });
    await expect(page.getByTestId('dashboard-cards')).toBeVisible();
    await expect(page.getByTestId('stat-value').first()).toBeVisible();
    await expect(page.getByTestId('connection-status')).toHaveAttribute('data-status', 'connected');
    await shoot(page, 'dashboard');
  });

  test('admin users', async ({ openSession }) => {
    const { page } = await openSession('admin', { viewport: DESKTOP, goto: '/admin/users' });
    await expect(page.getByTestId('user-row').first()).toBeVisible();
    await shoot(page, 'admin-users');
  });

  test('mobile incident list', async ({ openSession }) => {
    const { page } = await openSession('riley', { viewport: MOBILE });
    await hideTestData(page);
    await gotoAuthed(page, '/incidents');
    await expect(page.getByTestId('incident-row').first()).toBeVisible();
    await expect(page.getByLabel('Incident list')).toHaveAttribute('aria-busy', 'false');
    await shoot(page, 'incident-list-mobile');
  });
});

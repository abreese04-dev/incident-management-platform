import { apiAs, createIncident, uniqueTitle } from '../support/api';
import { expect, test } from '../support/fixtures';
import { gotoAuthed, searchIncidents } from '../support/ui';

test.describe('Requester restrictions', () => {
  const staffOnlyRoutes = ['/dashboard', '/admin/users', '/admin/sla-policies', '/admin/audit'];

  test('a requester is redirected away from the dashboard and every admin page', async ({ openSession }) => {
    const { page } = await openSession('riley', { goto: '/incidents' });

    for (const route of staffOnlyRoutes) {
      await gotoAuthed(page, route);
      await expect(page, `${route} must not be reachable`).toHaveURL(/\/incidents$/);
      await expect(page.getByRole('heading', { level: 1, name: 'Incidents' })).toBeVisible();
    }
  });

  test('a requester sees no staff navigation', async ({ openSession }) => {
    const { page } = await openSession('riley', { goto: '/incidents' });

    await expect(page.getByTestId('nav-incidents')).toBeVisible();
    await expect(page.getByTestId('nav-dashboard')).toHaveCount(0);
    await expect(page.getByTestId('nav-admin-users')).toHaveCount(0);
    await expect(page.getByTestId('nav-admin-sla')).toHaveCount(0);
    await expect(page.getByTestId('nav-admin-audit')).toHaveCount(0);
    await expect(page.getByTestId('filter-mine')).toHaveCount(0);
  });

  test("a requester cannot see another requester's incident", async ({ openSession }) => {
    const others = await createIncident('morgan', { title: uniqueTitle('E2E morgan private') });
    const { page } = await openSession('riley', { goto: `/incidents/${others.id}` });

    await expect(page.getByText('Incident not found')).toBeVisible();
    await expect(page.getByTestId('incident-title')).toHaveCount(0);
    await expect(page.getByTestId('incident-description')).toHaveCount(0);

    // ...and it is absent from their list, even when searching for its exact title.
    await gotoAuthed(page, '/incidents');
    await searchIncidents(page, others.title);
    await expect(page.getByTestId('empty-state')).toBeVisible();
    await expect(page.getByTestId('incident-row')).toHaveCount(0);
  });

  test('a requester sees no staff-only controls on their own incident', async ({ openSession }) => {
    const mine = await createIncident('riley', { title: uniqueTitle('E2E riley own') });
    const { page } = await openSession('riley', { goto: `/incidents/${mine.id}` });

    await expect(page.getByTestId('incident-title')).toHaveText(mine.title);
    await expect(page.getByTestId('assign-to-me')).toHaveCount(0);
    await expect(page.getByTestId('assignee-input')).toHaveCount(0);
    await expect(page.getByTestId('edit-priority')).toHaveCount(0);
    await expect(page.getByTestId('edit-category')).toHaveCount(0);
    await expect(page.getByTestId('action-escalate')).toHaveCount(0);
    await expect(page.getByTestId('action-IN_PROGRESS')).toHaveCount(0);
    await expect(page.getByTestId('action-CLOSED')).toHaveCount(0);
    await expect(page.getByTestId('comment-internal')).toHaveCount(0);
    await expect(page.getByRole('tab', { name: 'History' })).toHaveCount(0);
    // They can still comment.
    await expect(page.getByTestId('comment-input')).toBeVisible();
  });

  test('the API refuses staff-only operations for a requester', async () => {
    const mine = await createIncident('riley');
    const api = await apiAs('riley');
    try {
      expect((await api.get(`/api/incidents/${mine.id}/history`)).status()).toBe(403);
      expect((await api.get('/api/users')).status()).toBe(403);
      expect((await api.get('/api/audit')).status()).toBe(403);
      const internal = await api.post(`/api/incidents/${mine.id}/comments`, {
        data: { body: 'sneaky', internal: true },
      });
      expect(internal.status()).toBe(403);
      const assign = await api.post(`/api/incidents/${mine.id}/assign`, {
        data: { version: mine.version, assigneeId: null },
      });
      expect(assign.status()).toBe(403);
    } finally {
      await api.dispose();
    }
  });
});

test.describe('Staff and admin access', () => {
  test('an agent is redirected away from the admin pages to the dashboard', async ({ openSession }) => {
    const { page } = await openSession('alex', { goto: '/dashboard' });

    for (const route of ['/admin/users', '/admin/sla-policies', '/admin/audit']) {
      await gotoAuthed(page, route);
      await expect(page, `${route} must not be reachable`).toHaveURL(/\/dashboard$/);
    }
    await expect(page.getByTestId('nav-admin-users')).toHaveCount(0);
  });

  test('an admin can open the users, SLA policies and audit pages', async ({ openSession }) => {
    const { page } = await openSession('admin', { goto: '/dashboard' });
    await expect(page.getByTestId('nav-admin-users')).toBeVisible();

    await page.getByTestId('nav-admin-users').click();
    await expect(page).toHaveURL(/\/admin\/users$/);
    await expect(page.getByRole('heading', { level: 1, name: 'Users' })).toBeVisible();
    // Six demo accounts at least.
    await expect(page.getByTestId('user-row').first()).toBeVisible();
    expect(await page.getByTestId('user-row').count()).toBeGreaterThanOrEqual(6);
    await expect(page.getByTestId('users-table')).toContainText('riley@ims.dev');

    await page.getByTestId('nav-admin-sla').click();
    await expect(page).toHaveURL(/\/admin\/sla-policies$/);
    await expect(page.getByRole('heading', { level: 1, name: 'SLA policies' })).toBeVisible();
    for (const p of ['P1', 'P2', 'P3', 'P4']) {
      await expect(page.getByTestId(`sla-${p}`)).toBeVisible();
    }

    await page.getByTestId('nav-admin-audit').click();
    await expect(page).toHaveURL(/\/admin\/audit$/);
    await expect(page.getByRole('heading', { level: 1, name: 'Audit log' })).toBeVisible();
    await expect(page.getByTestId('audit-row').first()).toBeVisible();
  });

  test('the admin audit log can be filtered by entity type', async ({ openSession }) => {
    const incident = await createIncident('riley', { title: uniqueTitle('E2E audit filter') });
    const { page } = await openSession('admin', { goto: '/admin/audit' });

    await page.getByTestId('audit-entity-type').click();
    await page.getByRole('option', { name: /incident/i }).click();
    await page.getByTestId('audit-entity-id').fill(String(incident.id));
    await page.getByTestId('audit-apply').click();

    const rows = page.getByTestId('audit-row');
    await expect(rows).toHaveCount(1);
    await expect(rows.first()).toContainText('Incident created');
  });
});

import { Page } from '@playwright/test';
import { createIncident, uniqueTitle } from '../support/api';
import { expect, test } from '../support/fixtures';
import { gotoAuthed, selectOption, snackbar } from '../support/ui';
import { USERS } from '../support/users';

/**
 * Optimistic concurrency: every incident mutation carries the version the client last saw, and a stale
 * version is answered with 409 STALE_VERSION. Agent B's page is kept deliberately stale: its WebSocket is
 * stubbed with a server that never answers the STOMP CONNECT, so no real-time update can refresh the page
 * before B acts. That keeps the test deterministic whether or not the real-time backend is running.
 */
test.describe('Concurrent edits', () => {
  /** Opens the incident as a staff member; with `stale` the page never receives real-time pushes. */
  async function openIncident(
    openSession: (role: 'alex' | 'sam') => Promise<{ page: Page }>,
    role: 'alex' | 'sam',
    incidentId: number,
    options: { stale?: boolean } = {},
  ): Promise<Page> {
    const { page } = await openSession(role);
    if (options.stale) {
      await page.routeWebSocket('**/ws', () => {
        /* Accept the socket and stay silent: the STOMP handshake never completes. */
      });
    }
    await gotoAuthed(page, `/incidents/${incidentId}`);
    await expect(page.getByTestId('incident-title')).toBeVisible();
    return page;
  }

  const staleMessage = 'Updated by someone else, reloaded';

  test('a stale priority change shows the "updated by someone else" message and reloads', async ({
    openSession,
  }) => {
    const incident = await createIncident('riley', { title: uniqueTitle('E2E stale priority'), priority: 'P3' });
    const a = await openIncident(openSession, 'alex', incident.id);
    const b = await openIncident(openSession, 'sam', incident.id, { stale: true });

    // A raises the priority to P1.
    await selectOption(a, 'edit-priority', /P1/);
    await expect(snackbar(a, 'Priority updated')).toBeVisible();
    await expect(a.getByTestId('incident-header').getByTestId('priority-badge')).toContainText('P1');

    // B still shows P3 and tries to set P2 with the version it loaded.
    await expect(b.getByTestId('incident-header').getByTestId('priority-badge')).toContainText('P3');
    await selectOption(b, 'edit-priority', /P2/);

    await expect(snackbar(b, staleMessage)).toBeVisible();
    // B reloaded the incident: it now shows A's value, not the change B attempted.
    await expect(b.getByTestId('incident-header').getByTestId('priority-badge')).toContainText('P1');
    await expect(b.getByTestId('edit-priority')).toContainText('P1');
  });

  test('a stale assignment is rejected and the page reloads with the real assignee', async ({ openSession }) => {
    const incident = await createIncident('riley', { title: uniqueTitle('E2E stale assign') });
    const a = await openIncident(openSession, 'alex', incident.id);
    const b = await openIncident(openSession, 'sam', incident.id, { stale: true });
    const alex = USERS.alex.email;

    await a.getByTestId('assign-to-me').click();
    await expect(a.getByTestId('assignee-current')).toContainText(alex);

    await expect(b.getByTestId('assignee-current')).toContainText('Unassigned');
    await b.getByTestId('assign-to-me').click();

    await expect(snackbar(b, staleMessage)).toBeVisible();
    await expect(b.getByTestId('assignee-current')).toContainText(alex);
    await expect(b.getByTestId('assignee-current')).not.toContainText(USERS.sam.email);
  });

  test('a stale status transition is rejected and the new status is shown', async ({ openSession }) => {
    const incident = await createIncident('riley', { title: uniqueTitle('E2E stale transition') });
    const a = await openIncident(openSession, 'alex', incident.id);
    const b = await openIncident(openSession, 'sam', incident.id, { stale: true });

    await a.getByTestId('action-IN_PROGRESS').click();
    await expect(a.getByTestId('incident-header').getByTestId('status-badge')).toHaveText('In progress');

    await expect(b.getByTestId('incident-header').getByTestId('status-badge')).toHaveText('Open');
    await b.getByTestId('action-IN_PROGRESS').click();

    await expect(snackbar(b, staleMessage)).toBeVisible();
    await expect(b.getByTestId('incident-header').getByTestId('status-badge')).toHaveText('In progress');
    await expect(b.getByTestId('action-IN_PROGRESS')).toHaveCount(0);
    await expect(b.getByTestId('action-RESOLVED')).toBeVisible();
  });
});

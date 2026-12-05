import { apiAs, createIncident, uniqueTitle } from '../support/api';
import { expect, test } from '../support/fixtures';
import { USERS } from '../support/users';

/**
 * Real-time behaviour over WebSocket + STOMP (docs/api-contract.md, "Real-time").
 *
 * Both scenarios also exercise cross-instance fan-out: nginx round-robins WebSocket upgrades and REST calls
 * across the two API instances, so the browser that receives a push is usually connected to a different
 * instance than the one that handled the mutation. The push only arrives if the domain event goes through
 * Redis pub/sub and each instance relays it to its own sessions.
 *
 * Disabled until the M3 real-time backend lands: remove the `test.fixme` line in each test to enable it.
 */
test.describe('Real-time updates', () => {
  test('a requester sees their incident resolved without reloading', async ({ openSession }) => {
    test.fixme(true, 'requires M3 realtime backend');

    const incident = await createIncident('riley', { title: uniqueTitle('E2E realtime resolve') });
    const requester = await openSession('riley', { goto: `/incidents/${incident.id}` });
    await expect(requester.page.getByTestId('connection-status')).toHaveAttribute('data-status', 'connected');
    await expect(requester.page.getByTestId('incident-header').getByTestId('status-badge')).toHaveText('Open');

    const agent = await openSession('alex', { goto: `/incidents/${incident.id}` });
    await agent.page.getByTestId('assign-to-me').click();
    await expect(agent.page.getByTestId('assignee-current')).toContainText(USERS.alex.email);
    await agent.page.getByTestId('action-IN_PROGRESS').click();
    await expect(agent.page.getByTestId('incident-header').getByTestId('status-badge')).toHaveText('In progress');

    // The requester's page follows along with no navigation or reload.
    await expect(requester.page.getByTestId('incident-header').getByTestId('status-badge')).toHaveText(
      'In progress',
    );

    await agent.page.getByTestId('action-RESOLVED').click();
    await agent.page.getByTestId('confirm-dialog-input').fill('Rebooted the switch.');
    await agent.page.getByTestId('confirm-dialog-confirm').click();

    await expect(requester.page.getByTestId('incident-header').getByTestId('status-badge')).toHaveText('Resolved');
    await expect(requester.page.getByTestId('resolution-note')).toHaveText('Rebooted the switch.');
  });

  test("assigning an incident to another agent increments that agent's notification badge live", async ({
    openSession,
  }) => {
    test.fixme(true, 'requires M3 realtime backend');

    const incident = await createIncident('riley', { title: uniqueTitle('E2E realtime assign') });

    const samApi = await apiAs('sam');
    const before = ((await (await samApi.get('/api/notifications/unread-count')).json()) as { count: number }).count;
    await samApi.dispose();

    const sam = await openSession('sam', { goto: '/incidents' });
    await expect(sam.page.getByTestId('connection-status')).toHaveAttribute('data-status', 'connected');
    if (before === 0) {
      await expect(sam.page.getByTestId('notification-badge')).toHaveCount(0);
    } else {
      await expect(sam.page.getByTestId('notification-badge')).toHaveText(String(before));
    }

    // Alex assigns the incident to Sam through the picker.
    const alex = await openSession('alex', { goto: `/incidents/${incident.id}` });
    await alex.page.getByTestId('assignee-input').fill('Sam');
    await alex.page.getByTestId('assignee-option').filter({ hasText: 'Sam' }).first().click();
    await expect(alex.page.getByTestId('assignee-current')).toContainText(USERS.sam.email);

    // Sam's bell updates without any navigation.
    await expect(sam.page.getByTestId('notification-badge')).toHaveText(String(before + 1));

    // Opening the bell lists the new notification.
    await sam.page.getByTestId('notification-bell').click();
    await expect(sam.page.getByTestId('notification-item').first()).toContainText(incident.key);
  });
});

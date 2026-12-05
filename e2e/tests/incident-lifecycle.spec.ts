import { tokenFor, uniqueTitle } from '../support/api';
import { expect, test } from '../support/fixtures';
import { reloadAuthed, searchIncidents, selectOption, snackbar } from '../support/ui';

/**
 * One incident travels through its whole life across five tests, which share state and therefore run
 * in order. Each test opens its own freshly signed-in browser session.
 */
test.describe.configure({ mode: 'serial' });

test.describe('Incident lifecycle', () => {
  const title = uniqueTitle('E2E lifecycle printer offline');
  const description = 'The third floor printer shows a paper jam error that does not clear.';
  const internalNote = `Internal: check the fuser unit ${Date.now()}`;
  const publicComment = `Public: a technician is on the way ${Date.now()}`;
  const resolutionNote = 'Replaced the fuser unit and cleared the jam.';

  let incidentId = 0;
  let key = '';

  test('a requester creates an incident through the form, with validation', async ({ openSession }) => {
    const { page } = await openSession('riley', { goto: '/incidents' });

    await page.getByTestId('create-incident').click();
    await expect(page).toHaveURL(/\/incidents\/new$/);

    // Empty form: both required fields are flagged and nothing is sent.
    await page.getByTestId('incident-submit').click();
    await expect(page.getByText('Title is required')).toBeVisible();
    await expect(page.getByText('Description is required')).toBeVisible();
    await expect(page).toHaveURL(/\/incidents\/new$/);

    // Too short, and whitespace only.
    await page.getByTestId('incident-title').fill('ab');
    await page.getByTestId('incident-description').fill('   ');
    await page.getByTestId('incident-submit').click();
    await expect(page.getByText('Title must be at least 3 characters')).toBeVisible();
    await expect(page.getByText('Description is required')).toBeVisible();

    // Valid input.
    await page.getByTestId('incident-title').fill(title);
    await page.getByTestId('incident-description').fill(description);
    await selectOption(page, 'incident-priority', /P2/);
    await selectOption(page, 'incident-category', 'Network');
    await page.getByTestId('incident-submit').click();

    await expect(page).toHaveURL(/\/incidents\/\d+$/);
    incidentId = Number(new URL(page.url()).pathname.split('/').pop());
    await expect(page.getByTestId('incident-title')).toHaveText(title);
    await expect(page.getByTestId('incident-description')).toHaveText(description);
    await expect(page.getByTestId('incident-header').getByTestId('status-badge')).toHaveText('Open');
    await expect(page.getByTestId('incident-header').getByTestId('priority-badge')).toContainText('P2');
    key = (await page.getByTestId('incident-key').textContent())?.trim() ?? '';
    expect(key).toMatch(/^INC-\d+$/);

    // A requester gets no staff controls on their own incident.
    await expect(page.getByTestId('action-escalate')).toHaveCount(0);
    await expect(page.getByTestId('assign-to-me')).toHaveCount(0);
    await expect(page.getByTestId('edit-priority')).toHaveCount(0);
  });

  test('an agent finds it by search and the filter survives a reload', async ({ openSession }) => {
    const { page } = await openSession('alex', { goto: '/incidents' });

    await searchIncidents(page, title);
    await expect(page).toHaveURL((url) => url.searchParams.get('q') === title);
    const rows = page.getByTestId('incident-row');
    await expect(rows).toHaveCount(1);
    await expect(rows.first()).toContainText(title);
    await expect(rows.first().getByTestId('status-badge')).toHaveText('Open');

    await reloadAuthed(page);

    await expect(page.getByTestId('filter-search')).toHaveValue(title);
    await expect(page.getByTestId('incident-row')).toHaveCount(1);
    await expect(page.getByTestId('incident-row').first()).toContainText(title);

    await page.getByTestId('incident-link').first().click();
    await expect(page).toHaveURL(new RegExp(`/incidents/${incidentId}$`));
    await expect(page.getByTestId('incident-title')).toHaveText(title);
  });

  test('an agent assigns it to themselves and starts progress', async ({ openSession }) => {
    const { page } = await openSession('alex', { goto: `/incidents/${incidentId}` });
    const alex = tokenFor('alex').user.fullName;

    await expect(page.getByTestId('assignee-current')).toContainText('Unassigned');
    await page.getByTestId('assign-to-me').click();
    await expect(page.getByTestId('assignee-current')).toContainText(alex);
    await expect(page.getByTestId('assign-to-me')).toHaveCount(0);

    await page.getByTestId('action-IN_PROGRESS').click();
    await expect(page.getByTestId('incident-header').getByTestId('status-badge')).toHaveText('In progress');
    await expect(page.getByTestId('action-IN_PROGRESS')).toHaveCount(0);
    await expect(page.getByTestId('action-RESOLVED')).toBeVisible();
  });

  test('an internal note is visible to staff but not to the requester', async ({ openSession }) => {
    const agent = await openSession('alex', { goto: `/incidents/${incidentId}` });

    await agent.page.getByTestId('comment-internal').click();
    await agent.page.getByTestId('comment-input').fill(internalNote);
    await agent.page.getByTestId('comment-submit').click();
    const staffInternal = agent.page.getByTestId('comment-item').filter({ hasText: internalNote });
    await expect(staffInternal).toHaveAttribute('data-internal', 'true');
    await expect(staffInternal).toContainText('Internal note');

    // The toggle stays on after posting, so switch it off for the public comment.
    await agent.page.getByTestId('comment-internal').click();
    await agent.page.getByTestId('comment-input').fill(publicComment);
    await agent.page.getByTestId('comment-submit').click();
    await expect(agent.page.getByTestId('comment-item').filter({ hasText: publicComment })).toHaveAttribute(
      'data-internal',
      'false',
    );

    // The requester sees the public comment only.
    const requester = await openSession('riley', { goto: `/incidents/${incidentId}` });
    await expect(requester.page.getByTestId('comment-item').filter({ hasText: publicComment })).toBeVisible();
    await expect(requester.page.getByTestId('comment-item')).toHaveCount(1);
    await expect(requester.page.getByText(internalNote)).toHaveCount(0);
    await expect(requester.page.getByTestId('comment-internal')).toHaveCount(0);
    await expect(requester.page.getByRole('tab', { name: 'History' })).toHaveCount(0);
  });

  test('resolving needs a note; the requester sees RESOLVED and confirms the close', async ({ openSession }) => {
    const agent = await openSession('alex', { goto: `/incidents/${incidentId}` });

    await agent.page.getByTestId('action-RESOLVED').click();
    const confirm = agent.page.getByTestId('confirm-dialog-confirm');
    await expect(confirm).toBeDisabled();
    await agent.page.getByTestId('confirm-dialog-input').fill('   ');
    await expect(confirm).toBeDisabled();
    await agent.page.getByTestId('confirm-dialog-input').fill(resolutionNote);
    await expect(confirm).toBeEnabled();
    await confirm.click();

    await expect(agent.page.getByTestId('incident-header').getByTestId('status-badge')).toHaveText('Resolved');
    await expect(agent.page.getByTestId('resolution-note')).toHaveText(resolutionNote);

    const requester = await openSession('riley', { goto: `/incidents/${incidentId}` });
    const header = requester.page.getByTestId('incident-header');
    await expect(header.getByTestId('status-badge')).toHaveText('Resolved');
    await expect(requester.page.getByTestId('resolution-note')).toHaveText(resolutionNote);

    // The reporter may confirm (close) or reopen; nothing else.
    await expect(requester.page.getByTestId('action-IN_PROGRESS')).toBeVisible();
    await requester.page.getByTestId('action-CLOSED').click();
    await expect(header.getByTestId('status-badge')).toHaveText('Closed');
    await expect(requester.page.getByTestId('action-CLOSED')).toHaveCount(0);
    await expect(snackbar(requester.page, key)).toBeVisible();
  });

  test('staff history shows the audit trail', async ({ openSession }) => {
    const { page } = await openSession('alex', { goto: `/incidents/${incidentId}` });

    await page.getByRole('tab', { name: 'History' }).click();
    const events = page.getByTestId('history-event');
    // created, assigned, 3 x status change (in progress, resolved, closed), 2 comments
    await expect(events).toHaveCount(7);
    await expect(events.filter({ hasText: 'Incident created' })).toHaveCount(1);
    await expect(events.filter({ hasText: 'Assignment changed' })).toHaveCount(1);
    await expect(events.filter({ hasText: 'Status changed' })).toHaveCount(3);
    await expect(events.filter({ hasText: 'Comment added' })).toHaveCount(2);
    await expect(events.filter({ hasText: 'Incident created' })).toContainText(tokenFor('riley').user.fullName);
    await expect(events.filter({ hasText: 'Assignment changed' })).toContainText(tokenFor('alex').user.fullName);
  });
});

import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter, withComponentInputBinding } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { Subject } from 'rxjs';
import { incident } from '../../../testing/fixtures';
import { AuthStore } from '../../core/auth/auth.store';
import { IncidentDto, IncidentEvent, Status } from '../../core/models';
import { RealtimeService } from '../../core/realtime/realtime.service';
import { ToastService } from '../../core/toast.service';
import { IncidentDetail } from './incident-detail';

function dto(status: Status, version = 3): IncidentDto {
  return {
    ...incident({ id: 1, status, version }),
    description: 'It is smoking',
    responseDueAt: '2026-12-05T13:00:00Z',
    firstResponseAt: null,
    resolvedAt: null,
    closedAt: null,
    resolutionNote: null,
  };
}

describe('IncidentDetail', () => {
  let http: HttpTestingController;
  let harness: RouterTestingHarness;
  let toast: { info: ReturnType<typeof vi.fn>; success: ReturnType<typeof vi.fn>; error: ReturnType<typeof vi.fn>; withAction: ReturnType<typeof vi.fn> };
  let events$: Subject<IncidentEvent>;

  async function open(opts: { staff: boolean; userId: number; status: Status }) {
    events$ = new Subject();
    toast = { info: vi.fn(), success: vi.fn(), error: vi.fn(), withAction: vi.fn() };
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([{ path: 'incidents/:id', component: IncidentDetail }], withComponentInputBinding()),
        { provide: AuthStore, useValue: { isStaff: () => opts.staff, userId: () => opts.userId, isAdmin: () => false } },
        { provide: RealtimeService, useValue: { incidentEvents$: events$, notifications$: new Subject() } },
        { provide: ToastService, useValue: toast },
      ],
    });
    http = TestBed.inject(HttpTestingController);
    harness = await RouterTestingHarness.create();
    await harness.navigateByUrl('/incidents/1');
    http.expectOne('/api/incidents/1').flush(dto(opts.status));
    harness.detectChanges();
    // comments + (staff) history + assignee options are secondary requests
    http.match((r) => r.url.startsWith('/api/incidents/1/') || r.url === '/api/users').forEach((r) => r.flush([]));
    harness.detectChanges();
  }

  const el = () => harness.routeNativeElement as HTMLElement;
  const testIds = () => [...el().querySelectorAll('[data-testid^="action-"]')].map((b) => b.getAttribute('data-testid'));

  it('staff see only the transitions valid for IN_PROGRESS, plus escalate', async () => {
    await open({ staff: true, userId: 7, status: 'IN_PROGRESS' });
    expect(testIds()).toEqual(['action-ON_HOLD', 'action-RESOLVED', 'action-escalate']);
    expect(el().querySelector('[data-testid="incident-key"]')?.textContent).toContain('INC-1');
  });

  it('staff see Start work / Cancel on an OPEN incident', async () => {
    await open({ staff: true, userId: 7, status: 'OPEN' });
    expect(testIds()).toEqual(['action-IN_PROGRESS', 'action-CLOSED', 'action-escalate']);
  });

  it('Cancel is stroked (not filled) while Start work stays the filled primary action', async () => {
    await open({ staff: true, userId: 7, status: 'OPEN' });
    const start = el().querySelector('[data-testid="action-IN_PROGRESS"]') as HTMLElement;
    const cancel = el().querySelector('[data-testid="action-CLOSED"]') as HTMLElement;
    expect(start.className).toContain('mat-mdc-unelevated-button');
    expect(cancel.className).toContain('mat-mdc-outlined-button');
    expect(cancel.className).toContain('warn-action');
  });

  it('the reporter (requester) of a RESOLVED incident can only confirm or reopen; no history tab', async () => {
    await open({ staff: false, userId: 3, status: 'RESOLVED' }); // reporter id is 3 in the fixture
    expect(testIds()).toEqual(['action-CLOSED', 'action-IN_PROGRESS']);
    expect(el().querySelector('[data-testid="history-tab"]')).toBeNull();
    expect(el().textContent).not.toContain('History');
    expect(el().querySelector('[data-testid="comment-internal"]')).toBeNull();
  });

  it('another requester gets no actions at all', async () => {
    await open({ staff: false, userId: 99, status: 'RESOLVED' });
    expect(testIds()).toEqual([]);
  });

  it('on 409 STALE_VERSION shows "Updated by someone else, reloaded" and reloads the incident', async () => {
    await open({ staff: true, userId: 7, status: 'IN_PROGRESS' });

    (el().querySelector('[data-testid="action-ON_HOLD"]') as HTMLButtonElement).click();
    const post = http.expectOne('/api/incidents/1/transition');
    expect(post.request.body).toEqual({ version: 3, targetStatus: 'ON_HOLD' });
    post.flush(
      { status: 409, code: 'STALE_VERSION', detail: 'Incident was modified by someone else.' },
      { status: 409, statusText: 'Conflict' },
    );

    expect(toast.info).toHaveBeenCalledWith('Updated by someone else, reloaded');
    const reload = http.expectOne('/api/incidents/1');
    reload.flush(dto('ON_HOLD', 4));
    harness.detectChanges();
    expect(testIds()).toEqual(['action-IN_PROGRESS', 'action-escalate']);
  });

  it('reloads when a realtime event carries a newer version, and ignores stale or foreign ones', async () => {
    await open({ staff: true, userId: 7, status: 'OPEN' });
    const ev = (over: Partial<IncidentEvent>): IncidentEvent => ({
      type: 'STATUS_CHANGED', incidentId: 1, key: 'INC-1', status: 'IN_PROGRESS', priority: 'P2',
      assigneeId: null, version: 4, actorId: 9, occurredAt: '', ...over,
    });

    events$.next(ev({ version: 3 })); // same version as we have
    events$.next(ev({ incidentId: 2, version: 9 })); // another incident
    http.expectNone('/api/incidents/1');

    events$.next(ev({ version: 4 }));
    http.expectOne('/api/incidents/1').flush(dto('IN_PROGRESS', 4));
    harness.detectChanges();
    expect(el().querySelector('[data-testid="incident-header"]')?.classList.contains('flash')).toBe(true);
    expect(testIds()).toContain('action-RESOLVED');
  });
});

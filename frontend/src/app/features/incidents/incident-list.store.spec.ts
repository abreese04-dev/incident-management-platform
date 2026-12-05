import { TestBed } from '@angular/core/testing';
import { Subject, of } from 'rxjs';
import { incident } from '../../../testing/fixtures';
import { IncidentApi } from '../../core/api/incident.api';
import { AuthStore } from '../../core/auth/auth.store';
import { IncidentEvent, NotificationDto } from '../../core/models';
import { RealtimeService } from '../../core/realtime/realtime.service';
import { DEFAULT_FILTERS } from './incident-filters';
import { IncidentListStore, REALTIME_REFETCH_DEBOUNCE_MS } from './incident-list.store';

const event = (incidentId = 1): IncidentEvent => ({
  type: 'UPDATED',
  incidentId,
  key: `INC-${incidentId}`,
  status: 'OPEN',
  priority: 'P2',
  assigneeId: null,
  version: 2,
  actorId: 9,
  occurredAt: '2026-12-05T12:00:00Z',
});

describe('IncidentListStore', () => {
  let list: ReturnType<typeof vi.fn>;
  let events$: Subject<IncidentEvent>;
  let pushes$: Subject<NotificationDto>;
  let store: IncidentListStore;

  beforeEach(() => {
    vi.useFakeTimers();
    list = vi.fn(() => of({ content: [incident()], page: 0, size: 20, totalElements: 1, totalPages: 1 }));
    events$ = new Subject();
    pushes$ = new Subject();
    TestBed.configureTestingModule({
      providers: [
        IncidentListStore,
        { provide: IncidentApi, useValue: { list } },
        { provide: AuthStore, useValue: { userId: () => 42 } },
        { provide: RealtimeService, useValue: { incidentEvents$: events$, notifications$: pushes$ } },
      ],
    });
    store = TestBed.inject(IncidentListStore);
  });

  afterEach(() => vi.useRealTimers());

  it('loads the page for the given filters, mapping "My queue" to the current user', () => {
    store.load({ ...DEFAULT_FILTERS, mine: true, page: 1 });

    expect(list).toHaveBeenCalledTimes(1);
    expect(list.mock.calls[0][0]).toMatchObject({ assigneeId: 42, page: 1, sort: 'createdAt,desc' });
    expect(store.items()).toHaveLength(1);
    expect(store.total()).toBe(1);
    expect(store.loading()).toBe(false);
  });

  it('re-fetches the CURRENT page once, debounced, after a burst of realtime events', () => {
    store.load({ ...DEFAULT_FILTERS, page: 2 });
    list.mockClear();

    events$.next(event(1));
    vi.advanceTimersByTime(REALTIME_REFETCH_DEBOUNCE_MS - 100);
    events$.next(event(2));
    events$.next(event(3));
    vi.advanceTimersByTime(REALTIME_REFETCH_DEBOUNCE_MS - 1);
    expect(list).not.toHaveBeenCalled();

    vi.advanceTimersByTime(1);
    expect(list).toHaveBeenCalledTimes(1);
    expect(list.mock.calls[0][0]).toMatchObject({ page: 2 });
  });

  it('also refreshes when a push notification about an incident arrives (requesters)', () => {
    store.load(DEFAULT_FILTERS);
    list.mockClear();

    pushes$.next({ id: 1, type: 'STATUS_CHANGED', message: 'x', incidentId: 5, read: false, createdAt: '' });
    vi.advanceTimersByTime(REALTIME_REFETCH_DEBOUNCE_MS);
    expect(list).toHaveBeenCalledTimes(1);

    pushes$.next({ id: 2, type: 'ASSIGNED', message: 'y', incidentId: null, read: false, createdAt: '' });
    vi.advanceTimersByTime(REALTIME_REFETCH_DEBOUNCE_MS);
    expect(list).toHaveBeenCalledTimes(1);
  });

  it('does nothing on events before the first load', () => {
    events$.next(event());
    vi.advanceTimersByTime(REALTIME_REFETCH_DEBOUNCE_MS * 2);
    expect(list).not.toHaveBeenCalled();
  });
});

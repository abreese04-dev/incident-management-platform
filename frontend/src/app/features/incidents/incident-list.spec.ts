import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter, Router } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { BreakpointObserver } from '@angular/cdk/layout';
import { Subject, of } from 'rxjs';
import { incident } from '../../../testing/fixtures';
import { AuthStore } from '../../core/auth/auth.store';
import { RealtimeService } from '../../core/realtime/realtime.service';
import { IncidentList } from './incident-list';

function page(items = [incident({ id: 1, key: 'INC-1' }), incident({ id: 2, key: 'INC-2', assignee: { id: 7, fullName: 'Alex Agent', email: 'a@x' } })], total = 45) {
  return { content: items, page: 0, size: 20, totalElements: total, totalPages: 3 };
}

describe('IncidentList (URL <-> state)', () => {
  let http: HttpTestingController;
  let harness: RouterTestingHarness;
  let router: Router;

  beforeEach(async () => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([{ path: 'incidents', component: IncidentList }, { path: 'incidents/:id', children: [] }]),
        { provide: AuthStore, useValue: { isStaff: () => true, userId: () => 7, role: () => 'AGENT' } },
        { provide: RealtimeService, useValue: { incidentEvents$: new Subject(), notifications$: new Subject() } },
      ],
    });
    http = TestBed.inject(HttpTestingController);
    router = TestBed.inject(Router);
    harness = await RouterTestingHarness.create();
  });

  afterEach(() => http.verify());

  it('reads filter, sort and page state from the URL and sends them to the API', async () => {
    await harness.navigateByUrl('/incidents?status=OPEN&status=ON_HOLD&priority=P1&mine=1&sort=priority&dir=asc&page=1&q=vpn');

    const req = http.expectOne((r) => r.url === '/api/incidents');
    const p = req.request.params;
    expect(p.getAll('status')).toEqual(['OPEN', 'ON_HOLD']);
    expect(p.getAll('priority')).toEqual(['P1']);
    expect(p.get('assigneeId')).toBe('7');
    expect(p.get('sort')).toBe('priority,asc');
    expect(p.get('page')).toBe('1');
    expect(p.get('q')).toBe('vpn');
    req.flush(page());
  });

  it('collapses the filters behind a toggle with the active count when compact', async () => {
    const bp = TestBed.inject(BreakpointObserver);
    vi.spyOn(bp, 'observe').mockReturnValue(of({ matches: true, breakpoints: {} }));
    await harness.navigateByUrl('/incidents?status=OPEN&priority=P1');
    http.expectOne((r) => r.url === '/api/incidents').flush(page());
    harness.detectChanges();
    const root = harness.routeNativeElement as HTMLElement;
    const toggle = root.querySelector('[data-testid="filters-toggle"]') as HTMLButtonElement;
    expect(toggle.textContent).toContain('Filters (2)');
    expect(toggle.getAttribute('aria-expanded')).toBe('false');
    expect((root.querySelector('#incident-filters') as HTMLElement).hidden).toBe(true);
    toggle.click();
    harness.detectChanges();
    expect((root.querySelector('#incident-filters') as HTMLElement).hidden).toBe(false);
    expect(toggle.getAttribute('aria-expanded')).toBe('true');
  });

  it('renders incident rows with test ids and the contract fields', async () => {
    await harness.navigateByUrl("/incidents");
    http.expectOne((r) => r.url === '/api/incidents').flush(page());
    harness.detectChanges();

    const rows = (harness.routeNativeElement as HTMLElement).querySelectorAll('[data-testid="incident-row"]');
    expect(rows).toHaveLength(2);
    expect(rows[0].textContent).toContain('INC-1');
    expect(rows[0].textContent).toContain('Printer on fire');
    expect(rows[0].textContent).toContain('Unassigned');
    expect(rows[1].textContent).toContain('Alex Agent');
    expect((harness.routeNativeElement as HTMLElement).querySelector('[data-testid="create-incident"]')).not.toBeNull();
  });

  it('shows the empty state when nothing matches', async () => {
    await harness.navigateByUrl('/incidents?q=zzz');
    http.expectOne((r) => r.url === '/api/incidents').flush(page([], 0));
    harness.detectChanges();

    const el = harness.routeNativeElement as HTMLElement;
    expect(el.querySelector('[data-testid="empty-state"]')?.textContent).toContain('No incidents match your filters');
  });

  it('back/forward navigation re-queries with the URL state', async () => {
    await harness.navigateByUrl('/incidents');
    http.expectOne((r) => r.url === '/api/incidents').flush(page());

    await router.navigateByUrl('/incidents?breached=1&page=2');
    harness.detectChanges();
    const req = http.expectOne((r) => r.url === '/api/incidents');
    expect(req.request.params.get('breached')).toBe('true');
    expect(req.request.params.get('page')).toBe('2');
    req.flush(page());
  });

  it('ignores unknown sort fields in the URL instead of sending a 400-causing request', async () => {
    await harness.navigateByUrl('/incidents?sort=password');
    const req = http.expectOne((r) => r.url === '/api/incidents');
    expect(req.request.params.get('sort')).toBe('createdAt,desc');
    req.flush(page());
  });
});


import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { AnalyticsSummary } from '../../core/models';
import { Dashboard, shortDate } from './dashboard';

function summary(over: Partial<AnalyticsSummary> = {}): AnalyticsSummary {
  return {
    windowDays: 30,
    generatedAt: '2026-12-05T12:00:00Z',
    openIncidents: 12,
    unassignedIncidents: 3,
    breachedOpenIncidents: 1,
    createdInWindow: 40,
    resolvedInWindow: 35,
    slaCompliancePercent: 91.25,
    meanTimeToResolveMinutes: 135,
    meanTimeToRespondMinutes: 18,
    byStatus: { OPEN: 5, IN_PROGRESS: 4, ON_HOLD: 3, RESOLVED: 20, CLOSED: 8 },
    byPriority: { P1: 1, P2: 3, P3: 6, P4: 2 },
    byCategory: { NETWORK: 10, HARDWARE: 5, SOFTWARE: 15, ACCESS: 4, SECURITY: 1, OTHER: 5 },
    dailyVolume: [
      { date: '2026-12-03', created: 4, resolved: 2 },
      { date: '2026-12-04', created: 0, resolved: 5 },
    ],
    agentWorkload: [
      { agent: { id: 1, fullName: 'Alex Agent', email: 'a@x' }, open: 6 },
      { agent: { id: 2, fullName: 'Sam Support', email: 's@x' }, open: 3 },
    ],
    ...over,
  };
}

describe('Dashboard', () => {
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  function render() {
    const fixture = TestBed.createComponent(Dashboard);
    fixture.detectChanges();
    return fixture;
  }
  const values = (el: HTMLElement) =>
    Object.fromEntries(
      [...el.querySelectorAll('app-stat-card')].map((c) => [c.getAttribute('data-testid'), c.querySelector('[data-testid="stat-value"]')?.textContent?.trim()]),
    );

  it('loads the 30 day window by default and formats the metrics as h/m', () => {
    const fixture = render();
    const req = http.expectOne((r) => r.url === '/api/analytics/summary');
    expect(req.request.params.get('days')).toBe('30');
    req.flush(summary());
    fixture.detectChanges();

    expect(values(fixture.nativeElement)).toEqual({
      'stat-open': '12',
      'stat-unassigned': '3',
      'stat-breached': '1',
      'stat-sla': '91.3%',
      'stat-mttr': '2h 15m',
      'stat-mttrespond': '18m',
    });
    expect(fixture.nativeElement.querySelectorAll('[data-testid="agent-workload"] li')).toHaveLength(2);
    expect(fixture.nativeElement.querySelectorAll('app-bar-chart')).toHaveLength(4);
  });

  it('shows n/a for null metrics instead of breaking', () => {
    const fixture = render();
    http
      .expectOne((r) => r.url === '/api/analytics/summary')
      .flush(summary({ slaCompliancePercent: null, meanTimeToResolveMinutes: null, meanTimeToRespondMinutes: null, agentWorkload: [], dailyVolume: [] }));
    fixture.detectChanges();

    const v = values(fixture.nativeElement);
    expect(v['stat-sla']).toBe('n/a');
    expect(v['stat-mttr']).toBe('n/a');
    expect(v['stat-mttrespond']).toBe('n/a');
    expect(fixture.nativeElement.textContent).toContain('No active staff');
  });

  it('re-queries when the window changes', () => {
    const fixture = render();
    http.expectOne((r) => r.url === '/api/analytics/summary').flush(summary());
    fixture.detectChanges();

    (fixture.nativeElement.querySelector('[data-testid="window-7"] button') as HTMLButtonElement).click();
    fixture.detectChanges();

    const req = http.expectOne((r) => r.url === '/api/analytics/summary');
    expect(req.request.params.get('days')).toBe('7');
    req.flush(summary({ windowDays: 7 }));
  });

  it('formats chart dates in UTC', () => {
    expect(shortDate('2026-12-05')).toBe('Dec 5');
    expect(shortDate('garbage')).toBe('garbage');
  });
});

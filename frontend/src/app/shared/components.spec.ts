import { TestBed } from '@angular/core/testing';
import { BarChart, BarSeries, computeLayout, niceMax } from './bar-chart';
import { PriorityBadge } from './priority-badge';
import { SlaChip } from './sla-chip';
import { StatusBadge } from './status-badge';
import { Status } from '../core/models';

describe('StatusBadge', () => {
  const labels: [Status, string][] = [
    ['OPEN', 'Open'],
    ['IN_PROGRESS', 'In progress'],
    ['ON_HOLD', 'On hold'],
    ['RESOLVED', 'Resolved'],
    ['CLOSED', 'Closed'],
  ];

  for (const [status, label] of labels) {
    it(`shows readable text for ${status} (colour is never the only signal)`, () => {
      const fixture = TestBed.createComponent(StatusBadge);
      fixture.componentRef.setInput('status', status);
      fixture.detectChanges();

      const el: HTMLElement = fixture.nativeElement.querySelector('[data-testid="status-badge"]');
      expect(el.textContent?.trim()).toBe(label);
      expect(el.getAttribute('data-status')).toBe(status);
    });
  }

  it('updates when the input changes', () => {
    const fixture = TestBed.createComponent(StatusBadge);
    fixture.componentRef.setInput('status', 'OPEN');
    fixture.detectChanges();
    fixture.componentRef.setInput('status', 'RESOLVED');
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent.trim()).toBe('Resolved');
  });
});

describe('PriorityBadge', () => {
  it('shows the code and name, or only the code when compact', () => {
    const fixture = TestBed.createComponent(PriorityBadge);
    fixture.componentRef.setInput('priority', 'P1');
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent.trim()).toBe('P1 Critical');

    fixture.componentRef.setInput('compact', true);
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent.trim()).toBe('P1');
  });
});

describe('SlaChip', () => {
  it('shows the state with a countdown while the incident is open', () => {
    const fixture = TestBed.createComponent(SlaChip);
    fixture.componentRef.setInput('state', 'AT_RISK');
    fixture.componentRef.setInput('dueAt', new Date(Date.now() + 90 * 60_000 + 30_000).toISOString());
    fixture.detectChanges();

    const text = fixture.nativeElement.textContent as string;
    expect(text).toContain('At risk');
    expect(text).toMatch(/1h 30m left/);
  });

  it('shows how overdue a breached incident is', () => {
    const fixture = TestBed.createComponent(SlaChip);
    fixture.componentRef.setInput('state', 'BREACHED');
    fixture.componentRef.setInput('dueAt', new Date(Date.now() - 125 * 60_000 - 30_000).toISOString());
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toMatch(/Breached\s*2h 5m over/);
  });

  it('labels a breach before the resolution deadline as a missed response', () => {
    const fixture = TestBed.createComponent(SlaChip);
    fixture.componentRef.setInput('state', 'BREACHED');
    fixture.componentRef.setInput('dueAt', new Date(Date.now() + 5 * 3_600_000 + 30_000).toISOString());
    fixture.detectChanges();
    const text = fixture.nativeElement.textContent as string;
    expect(text).toContain('Response missed');
    expect(text).toMatch(/5h 0m left|5h left/);
    expect(text).not.toContain('Breached');
  });

  it('hides the countdown once the incident is final or the SLA was met', () => {
    const fixture = TestBed.createComponent(SlaChip);
    fixture.componentRef.setInput('state', 'MET');
    fixture.componentRef.setInput('dueAt', new Date(Date.now() + 3_600_000).toISOString());
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).not.toContain('left');

    fixture.componentRef.setInput('state', 'BREACHED');
    fixture.componentRef.setInput('final', true);
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).not.toContain('overdue');
  });
});

describe('BarChart', () => {
  const series: BarSeries[] = [
    { name: 'Created', color: '#1565c0', values: [3, 0, 5] },
    { name: 'Resolved', color: '#2e7d32', values: [1, 2, 0] },
  ];
  const categories = ['Dec 1', 'Dec 2', 'Dec 3'];

  function render(extra: Record<string, unknown> = {}) {
    const fixture = TestBed.createComponent(BarChart);
    fixture.componentRef.setInput('title', 'Daily volume');
    fixture.componentRef.setInput('categories', categories);
    fixture.componentRef.setInput('series', series);
    for (const [k, v] of Object.entries(extra)) fixture.componentRef.setInput(k, v);
    fixture.detectChanges();
    return fixture;
  }

  it('renders one accessible SVG with title, desc and a bar per non-zero value', () => {
    const el: HTMLElement = render().nativeElement;
    const svg = el.querySelector('svg')!;

    expect(svg.getAttribute('role')).toBe('img');
    expect(el.querySelector('svg title')?.textContent).toBe('Daily volume');
    expect(el.querySelector('svg desc')?.textContent).toContain('Created: Dec 1 3');
    const labelledBy = svg.getAttribute('aria-labelledby')!;
    expect(labelledBy.split(' ').every((id) => el.querySelector(`#${id}`))).toBe(true);

    const bars = el.querySelectorAll('rect.bar');
    expect(bars).toHaveLength(4); // 3 created/resolved pairs minus the two zeros
    expect(bars[0].getAttribute('aria-label')).toBe('Dec 1, Created: 3');
  });

  it('provides the data as a screen-reader table and a legend for multiple series', () => {
    const el: HTMLElement = render().nativeElement;
    expect(el.querySelectorAll('table.sr-only tbody tr')).toHaveLength(3);
    expect(el.querySelectorAll('.legend li')).toHaveLength(2);
  });

  it('stacks series into one column per category', () => {
    const grouped = computeLayout(categories, series, { width: 600, height: 240, stacked: false, horizontal: false });
    const stacked = computeLayout(categories, series, { width: 600, height: 240, stacked: true, horizontal: false });

    // grouped bars are half as wide as stacked ones
    expect(stacked.bars[0].w).toBeGreaterThan(grouped.bars[0].w);
    // first category: created(3) sits under resolved(1) in the stack, so resolved starts higher up
    expect(stacked.bars[1].y).toBeLessThan(stacked.bars[0].y);
    expect(stacked.bars[1].y + stacked.bars[1].h).toBeCloseTo(stacked.bars[0].y, 5);
  });

  it('draws horizontal bars when asked and survives empty data', () => {
    const h = render({ horizontal: true }).nativeElement as HTMLElement;
    expect(h.querySelectorAll('rect.bar').length).toBe(4);

    const empty = TestBed.createComponent(BarChart);
    empty.componentRef.setInput('title', 'Empty');
    empty.componentRef.setInput('categories', []);
    empty.componentRef.setInput('series', []);
    expect(() => empty.detectChanges()).not.toThrow();
    expect(empty.nativeElement.querySelectorAll('rect.bar')).toHaveLength(0);
  });

  it('niceMax rounds axis bounds up', () => {
    expect(niceMax(0)).toBe(1);
    expect(niceMax(3)).toBe(5);
    expect(niceMax(7)).toBe(10);
    expect(niceMax(130)).toBe(200);
  });
});

import { ChangeDetectionStrategy, Component, computed, effect, inject, signal, untracked } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatButtonToggleModule } from '@angular/material/button-toggle';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressBarModule } from '@angular/material/progress-bar';
import { AnalyticsApi } from '../../core/api/admin.api';
import {
  AnalyticsSummary,
  CATEGORIES,
  CATEGORY_LABEL,
  PRIORITIES,
  PRIORITY_LABEL,
  STATUSES,
  STATUS_LABEL,
} from '../../core/models';
import { BarChart, BarSeries } from '../../shared/bar-chart';
import { EmptyState } from '../../shared/empty-state';
import { formatDuration, formatPercent } from '../../shared/format';
import { PageHeader } from '../../shared/page-header';
import { StatCard, StatTone } from '../../shared/stat-card';
import { UserAvatar } from '../../shared/user-avatar';

export const WINDOWS = [7, 30, 90] as const;

const PRIORITY_COLORS = ['#c62828', '#ef6c00', '#f9a825', '#00897b'];
const STATUS_COLORS = ['#1565c0', '#5e35b1', '#ef6c00', '#2e7d32', '#607d8b'];
const CATEGORY_COLOR = '#1565c0';

export function shortDate(isoDate: string): string {
  const d = new Date(`${isoDate}T00:00:00Z`);
  return Number.isNaN(d.getTime())
    ? isoDate
    : d.toLocaleDateString('en-US', { month: 'short', day: 'numeric', timeZone: 'UTC' });
}

@Component({
  selector: 'app-dashboard',
  imports: [
    MatButtonModule,
    MatButtonToggleModule,
    MatIconModule,
    MatProgressBarModule,
    BarChart,
    EmptyState,
    PageHeader,
    StatCard,
    UserAvatar,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './dashboard.html',
  styleUrl: './dashboard.scss',
})
export class Dashboard {
  private readonly api = inject(AnalyticsApi);

  protected readonly windows = WINDOWS;
  protected readonly days = signal<number>(30);
  protected readonly summary = signal<AnalyticsSummary | null>(null);
  protected readonly loading = signal(false);
  protected readonly failed = signal(false);

  protected readonly cards = computed(() => {
    const s = this.summary();
    if (!s) return [];
    const breachedTone: StatTone = s.breachedOpenIncidents > 0 ? 'bad' : 'good';
    const compliance = s.slaCompliancePercent;
    const complianceTone: StatTone = compliance === null ? 'neutral' : compliance >= 90 ? 'good' : compliance >= 75 ? 'warn' : 'bad';
    return [
      { id: 'open', label: 'Open incidents', value: String(s.openIncidents), hint: 'Open, in progress or on hold', icon: 'inbox', tone: 'neutral' as StatTone },
      { id: 'unassigned', label: 'Unassigned', value: String(s.unassignedIncidents), hint: 'Open with no assignee', icon: 'person_off', tone: (s.unassignedIncidents > 0 ? 'warn' : 'good') as StatTone },
      { id: 'breached', label: 'Breached (open)', value: String(s.breachedOpenIncidents), hint: 'Past resolution due date', icon: 'alarm', tone: breachedTone },
      { id: 'sla', label: 'SLA compliance', value: formatPercent(compliance), hint: `Resolved in last ${s.windowDays} days`, icon: 'verified', tone: complianceTone },
      { id: 'mttr', label: 'Mean time to resolve', value: formatDuration(s.meanTimeToResolveMinutes), hint: `${s.resolvedInWindow} resolved in window`, icon: 'timer', tone: 'neutral' as StatTone },
      { id: 'mttrespond', label: 'Mean time to respond', value: formatDuration(s.meanTimeToRespondMinutes), hint: `${s.createdInWindow} created in window`, icon: 'reply', tone: 'neutral' as StatTone },
    ];
  });

  protected readonly volume = computed(() => {
    const v = this.summary()?.dailyVolume ?? [];
    return {
      categories: v.map((d) => shortDate(d.date)),
      series: [
        { name: 'Created', color: '#1565c0', values: v.map((d) => d.created) },
        { name: 'Resolved', color: '#2e7d32', values: v.map((d) => d.resolved) },
      ] as BarSeries[],
    };
  });

  protected readonly byPriority = computed(() => {
    const m = this.summary()?.byPriority;
    return {
      categories: PRIORITIES.map((p) => `${p} ${PRIORITY_LABEL[p]}`),
      series: [{ name: 'Open incidents', color: '#1565c0', values: PRIORITIES.map((p) => m?.[p] ?? 0) }] as BarSeries[],
      colors: PRIORITY_COLORS,
    };
  });

  protected readonly byStatus = computed(() => {
    const m = this.summary()?.byStatus;
    return {
      categories: STATUSES.map((s) => STATUS_LABEL[s]),
      series: [{ name: 'Incidents', color: '#1565c0', values: STATUSES.map((s) => m?.[s] ?? 0) }] as BarSeries[],
      colors: STATUS_COLORS,
    };
  });

  protected readonly byCategory = computed(() => {
    const m = this.summary()?.byCategory;
    return {
      categories: CATEGORIES.map((c) => CATEGORY_LABEL[c]),
      series: [{ name: 'Created in window', color: CATEGORY_COLOR, values: CATEGORIES.map((c) => m?.[c] ?? 0) }] as BarSeries[],
    };
  });

  protected readonly workload = computed(() => {
    const list = this.summary()?.agentWorkload ?? [];
    const max = Math.max(1, ...list.map((w) => w.open));
    return list.map((w) => ({ ...w, pct: (w.open / max) * 100 }));
  });

  constructor() {
    effect(() => {
      const days = this.days();
      untracked(() => this.load(days));
    });
  }

  protected setDays(days: number): void {
    this.days.set(days);
  }

  protected refresh(): void {
    this.load(this.days());
  }

  private load(days: number): void {
    this.loading.set(true);
    this.failed.set(false);
    this.api.summary(days).subscribe({
      next: (s) => {
        // Ignore a slow response for a window the user has already left.
        if (s.windowDays === undefined || s.windowDays === this.days()) this.summary.set(s);
        this.loading.set(false);
      },
      error: () => {
        this.failed.set(true);
        this.loading.set(false);
      },
    });
  }
}

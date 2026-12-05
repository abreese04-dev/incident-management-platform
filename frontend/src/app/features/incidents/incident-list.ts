import { BreakpointObserver } from '@angular/cdk/layout';
import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, effect, inject, signal, untracked } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatPaginatorModule, PageEvent } from '@angular/material/paginator';
import { MatSelectModule } from '@angular/material/select';
import { MatSortModule, Sort } from '@angular/material/sort';
import { MatTableModule } from '@angular/material/table';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { map } from 'rxjs';
import { AuthStore } from '../../core/auth/auth.store';
import { CATEGORY_LABEL, Category, INCIDENT_SORT_FIELDS, IncidentSortField, IncidentSummary } from '../../core/models';
import { EmptyState } from '../../shared/empty-state';
import { PageHeader } from '../../shared/page-header';
import { PriorityBadge } from '../../shared/priority-badge';
import { RelativeTimePipe } from '../../shared/relative-time.pipe';
import { SlaChip } from '../../shared/sla-chip';
import { StatusBadge } from '../../shared/status-badge';
import { UserAvatar } from '../../shared/user-avatar';
import { IncidentFilterBar } from './incident-filter-bar';
import {
  IncidentFilters,
  PAGE_SIZE_OPTIONS,
  activeFilterCount,
  filtersFromParams,
  filtersToParams,
} from './incident-filters';
import { IncidentListStore } from './incident-list.store';

const SORT_LABEL: Record<IncidentSortField, string> = {
  createdAt: 'Created',
  updatedAt: 'Last updated',
  priority: 'Priority',
  status: 'Status',
  resolutionDueAt: 'SLA due',
};

@Component({
  selector: 'app-incident-list',
  imports: [
    DatePipe,
    RouterLink,
    MatButtonModule,
    MatFormFieldModule,
    MatIconModule,
    MatPaginatorModule,
    MatSelectModule,
    MatSortModule,
    MatTableModule,
    EmptyState,
    PageHeader,
    PriorityBadge,
    RelativeTimePipe,
    SlaChip,
    StatusBadge,
    UserAvatar,
    IncidentFilterBar,
  ],
  providers: [IncidentListStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './incident-list.html',
  styleUrl: './incident-list.scss',
})
export class IncidentList {
  protected readonly store = inject(IncidentListStore);
  protected readonly auth = inject(AuthStore);
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);
  private readonly breakpoints = inject(BreakpointObserver);

  protected readonly columns = ['key', 'title', 'status', 'priority', 'category', 'assignee', 'sla', 'created'];
  protected readonly catLabel = (c: Category) => CATEGORY_LABEL[c];
  protected readonly pageSizes = PAGE_SIZE_OPTIONS;
  protected readonly sortFields = INCIDENT_SORT_FIELDS;
  protected readonly sortLabel = SORT_LABEL;
  protected readonly skeletonRows = [1, 2, 3, 4, 5, 6];
  protected readonly trackById = (_: number, i: IncidentSummary) => i.id;

  protected readonly compact = toSignal(
    this.breakpoints.observe('(max-width: 599.98px)').pipe(map((r) => r.matches)),
    { initialValue: false },
  );

  private readonly queryParams = toSignal(this.route.queryParams, { initialValue: {} });
  /** The URL is the single source of truth for filter, sort and page state. */
  protected readonly filters = computed(() => filtersFromParams(this.queryParams()));
  protected readonly activeCount = computed(() => activeFilterCount(this.filters()));
  protected readonly hasFilters = computed(() => this.activeCount() > 0);
  /** Mobile only: the filter panel is collapsed by default. Desktop always shows it. */
  protected readonly filtersOpen = signal(false);

  constructor() {
    effect(() => {
      const f = this.filters();
      untracked(() => this.store.load(f));
    });
  }

  protected onFilters(next: IncidentFilters): void {
    const prev = this.filters();
    this.navigate(next, next.q !== prev.q);
  }

  protected onSort(sort: Sort): void {
    const f = this.filters();
    const field = sort.active as IncidentSortField;
    if (!INCIDENT_SORT_FIELDS.includes(field)) return;
    // matSort emits '' when cleared: fall back to the default order.
    this.navigate(
      sort.direction
        ? { ...f, sort: field, dir: sort.direction, page: 0 }
        : { ...f, sort: 'createdAt', dir: 'desc', page: 0 },
    );
  }

  protected onSortField(field: IncidentSortField): void {
    this.navigate({ ...this.filters(), sort: field, page: 0 });
  }

  protected toggleDir(): void {
    const f = this.filters();
    this.navigate({ ...f, dir: f.dir === 'asc' ? 'desc' : 'asc', page: 0 });
  }

  protected onPage(e: PageEvent): void {
    this.navigate({ ...this.filters(), page: e.pageIndex, size: e.pageSize });
  }

  protected clearFilters(): void {
    const f = this.filters();
    this.navigate({
      ...f,
      q: '',
      status: [],
      priority: [],
      category: null,
      mine: false,
      unassigned: false,
      breached: false,
      page: 0,
    });
  }

  protected open(incident: IncidentSummary): void {
    void this.router.navigate(['/incidents', incident.id]);
  }

  protected isFinal(i: IncidentSummary): boolean {
    return i.status === 'RESOLVED' || i.status === 'CLOSED';
  }

  private navigate(next: IncidentFilters, replaceUrl = false): void {
    void this.router.navigate([], {
      relativeTo: this.route,
      queryParams: filtersToParams(next),
      replaceUrl,
    });
  }
}

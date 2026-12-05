import { Injectable, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Subject, catchError, debounceTime, filter, map, merge, of, switchMap } from 'rxjs';
import { IncidentApi, IncidentQuery } from '../../core/api/incident.api';
import { AuthStore } from '../../core/auth/auth.store';
import { IncidentSummary, Page } from '../../core/models';
import { RealtimeService } from '../../core/realtime/realtime.service';
import { IncidentFilters, filtersToQuery } from './incident-filters';

/** How long to coalesce a burst of realtime events into one re-fetch. */
export const REALTIME_REFETCH_DEBOUNCE_MS = 500;

/**
 * State of the incident list page. Provided by the component (not root) so its
 * subscriptions die with it. Re-fetches the CURRENT page on realtime events,
 * debounced, without flashing the loading skeleton.
 */
@Injectable()
export class IncidentListStore {
  private readonly api = inject(IncidentApi);
  private readonly auth = inject(AuthStore);
  private readonly realtime = inject(RealtimeService);

  private readonly _page = signal<Page<IncidentSummary> | null>(null);
  private readonly _loading = signal(false);
  private readonly _error = signal<string | null>(null);
  private lastQuery: IncidentQuery | null = null;
  private readonly fetch$ = new Subject<{ query: IncidentQuery; silent: boolean }>();

  readonly items = computed(() => this._page()?.content ?? []);
  readonly total = computed(() => this._page()?.totalElements ?? 0);
  readonly loading = this._loading.asReadonly();
  readonly error = this._error.asReadonly();
  /** True only for the very first load (nothing to show yet), to drive the skeleton. */
  readonly initialLoading = computed(() => this._loading() && this._page() === null);

  constructor() {
    this.fetch$
      .pipe(
        switchMap(({ query, silent }) => {
          if (!silent) this._loading.set(true);
          return this.api.list(query).pipe(
            map((page) => ({ page, failed: false })),
            catchError(() => of({ page: null, failed: true })),
          );
        }),
        takeUntilDestroyed(),
      )
      .subscribe(({ page, failed }) => {
        if (page) {
          this._page.set(page);
          this._error.set(null);
        } else if (failed) {
          this._error.set('Could not load incidents.');
        }
        this._loading.set(false);
      });

    merge(
      this.realtime.incidentEvents$,
      this.realtime.notifications$.pipe(filter((n) => n.incidentId !== null)),
    )
      .pipe(debounceTime(REALTIME_REFETCH_DEBOUNCE_MS), takeUntilDestroyed())
      .subscribe(() => this.reload());
  }

  load(filters: IncidentFilters): void {
    this.lastQuery = filtersToQuery(filters, this.auth.userId());
    this.fetch$.next({ query: this.lastQuery, silent: false });
  }

  /** Silent refresh of the current page. */
  reload(): void {
    if (this.lastQuery) this.fetch$.next({ query: this.lastQuery, silent: true });
  }
}

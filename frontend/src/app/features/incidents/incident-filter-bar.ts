import { ChangeDetectionStrategy, Component, DestroyRef, computed, effect, inject, input, output } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatChipsModule } from '@angular/material/chips';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { debounceTime, distinctUntilChanged } from 'rxjs';
import {
  CATEGORIES,
  CATEGORY_LABEL,
  Category,
  PRIORITIES,
  PRIORITY_LABEL,
  Priority,
  STATUSES,
  STATUS_LABEL,
  Status,
} from '../../core/models';
import { IncidentFilters, activeFilterCount } from './incident-filters';

export const SEARCH_DEBOUNCE_MS = 300;

/** Reusable filter bar. Emits a NEW IncidentFilters (page reset to 0) on every change. */
@Component({
  selector: 'app-incident-filter-bar',
  imports: [
    ReactiveFormsModule,
    MatButtonModule,
    MatChipsModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    MatSelectModule,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <form class="bar" role="search" (submit)="$event.preventDefault()">
      <mat-form-field appearance="outline" class="search" subscriptSizing="dynamic">
        <mat-label>Search title or description</mat-label>
        <mat-icon matPrefix aria-hidden="true">search</mat-icon>
        <input matInput type="search" [formControl]="search" data-testid="filter-search" />
      </mat-form-field>

      <mat-form-field appearance="outline" subscriptSizing="dynamic">
        <mat-label>Status</mat-label>
        <mat-select multiple [value]="filters().status" (selectionChange)="patch({ status: $event.value })" data-testid="filter-status">
          @for (s of statuses; track s) {
            <mat-option [value]="s">{{ statusLabel[s] }}</mat-option>
          }
        </mat-select>
      </mat-form-field>

      <mat-form-field appearance="outline" subscriptSizing="dynamic">
        <mat-label>Priority</mat-label>
        <mat-select multiple [value]="filters().priority" (selectionChange)="patch({ priority: $event.value })" data-testid="filter-priority">
          @for (p of priorities; track p) {
            <mat-option [value]="p">{{ p }} {{ priorityLabel[p] }}</mat-option>
          }
        </mat-select>
      </mat-form-field>

      <mat-form-field appearance="outline" subscriptSizing="dynamic">
        <mat-label>Category</mat-label>
        <mat-select [value]="filters().category" (selectionChange)="patch({ category: $event.value })" data-testid="filter-category">
          <mat-option [value]="null">All categories</mat-option>
          @for (c of categories; track c) {
            <mat-option [value]="c">{{ categoryLabel[c] }}</mat-option>
          }
        </mat-select>
      </mat-form-field>
    </form>

    <div class="toggles">
      @if (staff()) {
        <mat-chip-listbox multiple aria-label="Quick filters">
          <mat-chip-option [selected]="filters().mine" (selectionChange)="patch({ mine: $event.selected })" data-testid="filter-mine">My queue</mat-chip-option>
          <mat-chip-option [selected]="filters().unassigned" (selectionChange)="patch({ unassigned: $event.selected })" data-testid="filter-unassigned">Unassigned</mat-chip-option>
          <mat-chip-option [selected]="filters().breached" (selectionChange)="patch({ breached: $event.selected })" data-testid="filter-breached">SLA breached</mat-chip-option>
        </mat-chip-listbox>
      }
      @if (activeCount() > 0) {
        <button mat-button type="button" (click)="clear()" data-testid="filter-clear">
          <mat-icon aria-hidden="true">filter_alt_off</mat-icon> Clear filters
        </button>
      }
    </div>
  `,
  styles: `
    :host { display: block; }
    .bar { display: grid; grid-template-columns: minmax(220px, 2fr) repeat(3, minmax(140px, 1fr)); gap: 12px; }
    .toggles { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; margin-top: 8px; }
    @media (max-width: 899.98px) { .bar { grid-template-columns: 1fr 1fr; } .search { grid-column: 1 / -1; } }
    @media (max-width: 479.98px) { .bar { grid-template-columns: 1fr; } }
  `,
})
export class IncidentFilterBar {
  readonly filters = input.required<IncidentFilters>();
  readonly staff = input(false);
  readonly filtersChange = output<IncidentFilters>();

  protected readonly statuses = STATUSES;
  protected readonly priorities = PRIORITIES;
  protected readonly categories = CATEGORIES;
  protected readonly statusLabel = STATUS_LABEL;
  protected readonly priorityLabel = PRIORITY_LABEL;
  protected readonly categoryLabel = CATEGORY_LABEL;

  protected readonly search = new FormControl('', { nonNullable: true });
  protected readonly activeCount = computed(() => activeFilterCount(this.filters()));

  constructor() {
    // Reflect external changes (back button, shared URL) in the search box.
    effect(() => {
      const q = this.filters().q;
      if (this.search.value !== q) this.search.setValue(q, { emitEvent: false });
    });

    this.search.valueChanges
      .pipe(debounceTime(SEARCH_DEBOUNCE_MS), distinctUntilChanged(), takeUntilDestroyed(inject(DestroyRef)))
      .subscribe((q) => {
        if (q.trim() !== this.filters().q) this.patch({ q: q.trim() });
      });
  }

  protected patch(change: Partial<{
    q: string;
    status: Status[];
    priority: Priority[];
    category: Category | null;
    mine: boolean;
    unassigned: boolean;
    breached: boolean;
  }>): void {
    this.filtersChange.emit({ ...this.filters(), ...change, page: 0 });
  }

  protected clear(): void {
    this.search.setValue('', { emitEvent: false });
    this.filtersChange.emit({
      ...this.filters(),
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
}

import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormBuilder, ReactiveFormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatPaginatorModule, PageEvent } from '@angular/material/paginator';
import { MatSelectModule } from '@angular/material/select';
import { MatTableModule } from '@angular/material/table';
import { RouterLink } from '@angular/router';
import { AuditApi, AuditQuery } from '../../core/api/admin.api';
import { AuditEventDto } from '../../core/models';
import { AUDIT_ACTIONS, AUDIT_ENTITY_TYPES, auditActionLabel, summarizeDetails } from '../../shared/audit-format';
import { EmptyState } from '../../shared/empty-state';
import { PageHeader } from '../../shared/page-header';

/** `yyyy-mm-dd` (local day boundary) -> ISO instant. */
function dayStart(value: string): string | undefined {
  return value ? new Date(`${value}T00:00:00`).toISOString() : undefined;
}
function dayEnd(value: string): string | undefined {
  return value ? new Date(`${value}T23:59:59.999`).toISOString() : undefined;
}

@Component({
  selector: 'app-admin-audit-log',
  imports: [
    DatePipe,
    ReactiveFormsModule,
    RouterLink,
    MatButtonModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    MatPaginatorModule,
    MatSelectModule,
    MatTableModule,
    EmptyState,
    PageHeader,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="page">
      <app-page-header title="Audit log" subtitle="Append-only record of changes across the platform" />

      <form class="surface-card filters" [formGroup]="form" (ngSubmit)="apply()" role="search">
        <mat-form-field appearance="outline" subscriptSizing="dynamic">
          <mat-label>Entity type</mat-label>
          <mat-select formControlName="entityType" data-testid="audit-entity-type">
            <mat-option value="">Any</mat-option>
            @for (t of entityTypes; track t) {
              <mat-option [value]="t">{{ t }}</mat-option>
            }
          </mat-select>
        </mat-form-field>
        <mat-form-field appearance="outline" subscriptSizing="dynamic">
          <mat-label>Entity ID</mat-label>
          <input matInput type="number" min="1" formControlName="entityId" data-testid="audit-entity-id" />
        </mat-form-field>
        <mat-form-field appearance="outline" subscriptSizing="dynamic">
          <mat-label>Actor user ID</mat-label>
          <input matInput type="number" min="1" formControlName="actorId" data-testid="audit-actor-id" />
        </mat-form-field>
        <mat-form-field appearance="outline" subscriptSizing="dynamic">
          <mat-label>Action</mat-label>
          <mat-select formControlName="action" data-testid="audit-action">
            <mat-option value="">Any</mat-option>
            @for (a of actions; track a) {
              <mat-option [value]="a">{{ label(a) }}</mat-option>
            }
          </mat-select>
        </mat-form-field>
        <mat-form-field appearance="outline" subscriptSizing="dynamic">
          <mat-label>From</mat-label>
          <input matInput type="date" formControlName="from" data-testid="audit-from" />
        </mat-form-field>
        <mat-form-field appearance="outline" subscriptSizing="dynamic">
          <mat-label>To</mat-label>
          <input matInput type="date" formControlName="to" data-testid="audit-to" />
        </mat-form-field>
        <div class="buttons">
          <button mat-flat-button type="submit" data-testid="audit-apply">Apply</button>
          <button mat-button type="button" (click)="reset()">Reset</button>
        </div>
      </form>

      <section class="surface-card list" aria-label="Audit events" [attr.aria-busy]="loading()">
        @if (!loading() && events().length === 0) {
          <app-empty-state icon="fact_check" title="No audit events" message="No events match these filters." />
        } @else {
          <div class="table-wrap">
            <table mat-table [dataSource]="events()" data-testid="audit-table">
              <ng-container matColumnDef="time">
                <th mat-header-cell *matHeaderCellDef>When</th>
                <td mat-cell *matCellDef="let e" class="nowrap">{{ e.createdAt | date: 'medium' }}</td>
              </ng-container>
              <ng-container matColumnDef="actor">
                <th mat-header-cell *matHeaderCellDef>Actor</th>
                <td mat-cell *matCellDef="let e">{{ e.actor ? e.actor.fullName : 'System' }}</td>
              </ng-container>
              <ng-container matColumnDef="action">
                <th mat-header-cell *matHeaderCellDef>Action</th>
                <td mat-cell *matCellDef="let e">{{ label(e.action) }}</td>
              </ng-container>
              <ng-container matColumnDef="entity">
                <th mat-header-cell *matHeaderCellDef>Entity</th>
                <td mat-cell *matCellDef="let e" class="nowrap">
                  @if (e.entityType === 'INCIDENT') {
                    <a [routerLink]="['/incidents', e.entityId]">INCIDENT #{{ e.entityId }}</a>
                  } @else {
                    {{ e.entityType }} #{{ e.entityId }}
                  }
                </td>
              </ng-container>
              <ng-container matColumnDef="details">
                <th mat-header-cell *matHeaderCellDef>Details</th>
                <td mat-cell *matCellDef="let e">
                  @for (line of details(e); track $index) {
                    <div class="detail">{{ line }}</div>
                  }
                </td>
              </ng-container>
              <tr mat-header-row *matHeaderRowDef="columns"></tr>
              <tr mat-row *matRowDef="let row; columns: columns" data-testid="audit-row"></tr>
            </table>
          </div>
        }
        <mat-paginator
          [length]="total()"
          [pageIndex]="pageIndex()"
          [pageSize]="pageSize()"
          [pageSizeOptions]="[20, 50, 100]"
          (page)="onPage($event)"
          aria-label="Select page of audit events"
        />
      </section>
    </div>
  `,
  styles: `
    .filters { display: grid; grid-template-columns: repeat(auto-fit, minmax(160px, 1fr)); gap: 12px; align-items: center; }
    .buttons { display: flex; gap: 8px; }
    .list { padding: 0; overflow: hidden; }
    .table-wrap { overflow-x: auto; }
    table { width: 100%; }
    td { vertical-align: top; padding-block: 8px; }
    .nowrap { white-space: nowrap; }
    .detail { font: var(--mat-sys-body-small); overflow-wrap: anywhere; }
  `,
})
export class AdminAuditLog {
  private readonly api = inject(AuditApi);
  private readonly fb = inject(FormBuilder).nonNullable;

  protected readonly columns = ['time', 'actor', 'action', 'entity', 'details'];
  protected readonly entityTypes = AUDIT_ENTITY_TYPES;
  protected readonly actions = AUDIT_ACTIONS;
  protected readonly label = auditActionLabel;
  protected readonly details = (e: AuditEventDto) => summarizeDetails(e.details);

  protected readonly form = this.fb.group({
    entityType: [''],
    entityId: [null as number | null],
    actorId: [null as number | null],
    action: [''],
    from: [''],
    to: [''],
  });

  protected readonly events = signal<AuditEventDto[]>([]);
  protected readonly total = signal(0);
  protected readonly pageIndex = signal(0);
  protected readonly pageSize = signal(20);
  protected readonly loading = signal(true);

  constructor() {
    this.load();
  }

  protected apply(): void {
    this.pageIndex.set(0);
    this.load();
  }

  protected reset(): void {
    this.form.reset();
    this.apply();
  }

  protected onPage(e: PageEvent): void {
    this.pageIndex.set(e.pageIndex);
    this.pageSize.set(e.pageSize);
    this.load();
  }

  private load(): void {
    const v = this.form.getRawValue();
    const query: AuditQuery = {
      entityType: v.entityType || undefined,
      entityId: v.entityId || null,
      actorId: v.actorId || null,
      action: v.action || undefined,
      from: dayStart(v.from),
      to: dayEnd(v.to),
      page: this.pageIndex(),
      size: this.pageSize(),
    };
    this.loading.set(true);
    this.api.list(query).subscribe({
      next: (p) => {
        this.events.set(p.content);
        this.total.set(p.totalElements);
        this.loading.set(false);
      },
      error: () => this.loading.set(false),
    });
  }
}

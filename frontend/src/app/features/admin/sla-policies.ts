import { ChangeDetectionStrategy, Component, WritableSignal, inject, signal } from '@angular/core';
import { FormBuilder, FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressBarModule } from '@angular/material/progress-bar';
import { SlaApi } from '../../core/api/admin.api';
import { applyServerErrors, problemOf } from '../../core/http/problem';
import { PRIORITY_LABEL, SlaPolicyDto } from '../../core/models';
import { ToastService } from '../../core/toast.service';
import { EmptyState } from '../../shared/empty-state';
import { formatDuration } from '../../shared/format';
import { PageHeader } from '../../shared/page-header';
import { PriorityBadge } from '../../shared/priority-badge';

@Component({
  selector: 'app-admin-sla-policies',
  imports: [ReactiveFormsModule, MatButtonModule, MatFormFieldModule, MatIconModule, MatInputModule, MatProgressBarModule, EmptyState, PageHeader, PriorityBadge],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="page">
      <app-page-header title="SLA policies" subtitle="Targets apply to new incidents and to priority changes. Values are in minutes." />

      @if (loading()) {
        <mat-progress-bar mode="indeterminate" aria-label="Loading policies" />
      }
      @if (failed()) {
        <app-empty-state icon="error_outline" title="Could not load SLA policies">
          <button mat-stroked-button type="button" (click)="load()">Retry</button>
        </app-empty-state>
      }

      <div class="policies">
        @for (row of rows(); track row.priority) {
          <form class="surface-card policy" [formGroup]="row.form" (ngSubmit)="save(row)" [attr.data-testid]="'sla-' + row.priority" novalidate>
            <div class="title">
              <app-priority-badge [priority]="row.priority" />
              <span class="muted">{{ labels[row.priority] }}</span>
            </div>
            <mat-form-field appearance="outline" subscriptSizing="dynamic">
              <mat-label>First response (minutes)</mat-label>
              <input matInput type="number" min="1" step="1" formControlName="responseMinutes" [attr.data-testid]="'sla-response-' + row.priority" />
              <mat-hint>{{ human(row.form.controls.responseMinutes.value) }}</mat-hint>
              @if (row.form.controls.responseMinutes.invalid) {
                <mat-error>{{ error(row.form.controls.responseMinutes) }}</mat-error>
              }
            </mat-form-field>
            <mat-form-field appearance="outline" subscriptSizing="dynamic">
              <mat-label>Resolution (minutes)</mat-label>
              <input matInput type="number" min="1" step="1" formControlName="resolutionMinutes" [attr.data-testid]="'sla-resolution-' + row.priority" />
              <mat-hint>{{ human(row.form.controls.resolutionMinutes.value) }}</mat-hint>
              @if (row.form.controls.resolutionMinutes.invalid) {
                <mat-error>{{ error(row.form.controls.resolutionMinutes) }}</mat-error>
              }
            </mat-form-field>
            <button mat-flat-button type="submit" [disabled]="row.saving() || row.form.pristine" [attr.data-testid]="'sla-save-' + row.priority">
              Save
            </button>
          </form>
        }
      </div>
    </div>
  `,
  styles: `
    .policies { display: flex; flex-direction: column; gap: 12px; }
    .policy { display: grid; grid-template-columns: 180px 1fr 1fr auto; gap: 16px; align-items: start; }
    .title { display: flex; flex-direction: column; gap: 4px; align-items: flex-start; padding-top: 8px; }
    @media (max-width: 899.98px) { .policy { grid-template-columns: 1fr 1fr; } .title { grid-column: 1 / -1; flex-direction: row; align-items: center; } }
    @media (max-width: 559.98px) { .policy { grid-template-columns: 1fr; } }
  `,
})
export class AdminSlaPolicies {
  private readonly api = inject(SlaApi);
  private readonly fb = inject(FormBuilder).nonNullable;
  private readonly toast = inject(ToastService);

  protected readonly labels = PRIORITY_LABEL;
  protected readonly loading = signal(true);
  protected readonly failed = signal(false);
  protected readonly rows = signal<PolicyRow[]>([]);

  constructor() {
    this.load();
  }

  protected human(minutes: number | null): string {
    return minutes && minutes > 0 ? formatDuration(minutes, { days: true }) : 'n/a';
  }

  protected error(c: { hasError(code: string): boolean; getError(code: string): unknown }): string {
    if (c.hasError('server')) return String(c.getError('server'));
    if (c.hasError('required')) return 'Required';
    return 'Enter a whole number of minutes, at least 1';
  }

  protected load(): void {
    this.loading.set(true);
    this.failed.set(false);
    this.api.list().subscribe({
      next: (list) => {
        this.rows.set(list.map((p) => this.toRow(p)));
        this.loading.set(false);
      },
      error: () => {
        this.failed.set(true);
        this.loading.set(false);
      },
    });
  }

  protected save(row: PolicyRow): void {
    if (row.form.invalid) {
      row.form.markAllAsTouched();
      return;
    }
    row.saving.set(true);
    this.api.update(row.priority, row.form.getRawValue()).subscribe({
      next: (p) => {
        row.form.reset({ responseMinutes: p.responseMinutes, resolutionMinutes: p.resolutionMinutes });
        row.saving.set(false);
        this.toast.success(`${p.priority} policy saved`);
      },
      error: (err: unknown) => {
        row.saving.set(false);
        if (problemOf(err)?.code === 'VALIDATION_FAILED') applyServerErrors(row.form, err);
      },
    });
  }

  private toRow(p: SlaPolicyDto): PolicyRow {
    return {
      priority: p.priority,
      saving: signal(false),
      form: this.fb.group({
        responseMinutes: [p.responseMinutes, [Validators.required, Validators.min(1), Validators.pattern(/^\d+$/)]],
        resolutionMinutes: [p.resolutionMinutes, [Validators.required, Validators.min(1), Validators.pattern(/^\d+$/)]],
      }),
    };
  }
}

interface PolicyRow {
  priority: SlaPolicyDto['priority'];
  saving: WritableSignal<boolean>;
  form: FormGroup<{ responseMinutes: FormControl<number>; resolutionMinutes: FormControl<number> }>;
}

import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatSelectModule } from '@angular/material/select';
import { Router, RouterLink } from '@angular/router';
import { IncidentApi } from '../../core/api/incident.api';
import { applyServerErrors, problemOf } from '../../core/http/problem';
import { CATEGORIES, CATEGORY_LABEL, PRIORITIES, PRIORITY_LABEL, Priority, Category } from '../../core/models';
import { ToastService } from '../../core/toast.service';
import { PageHeader } from '../../shared/page-header';

/** Limits from docs/api-contract.md */
export const TITLE_MIN = 3;
export const TITLE_MAX = 200;
export const DESCRIPTION_MIN = 1;
export const DESCRIPTION_MAX = 10000;

@Component({
  selector: 'app-incident-create',
  imports: [
    ReactiveFormsModule,
    RouterLink,
    MatButtonModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    MatProgressSpinnerModule,
    MatSelectModule,
    PageHeader,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="page narrow">
      <app-page-header title="New incident" subtitle="Describe the problem so the right person can pick it up." />

      <form class="surface-card form" [formGroup]="form" (ngSubmit)="submit()" novalidate>
        <mat-form-field appearance="outline">
          <mat-label>Title</mat-label>
          <input matInput formControlName="title" [maxlength]="titleMax" data-testid="incident-title" />
          <mat-hint align="end">{{ form.controls.title.value.length }} / {{ titleMax }}</mat-hint>
          @if (form.controls.title.hasError('required')) {
            <mat-error>Title is required</mat-error>
          } @else if (form.controls.title.hasError('minlength')) {
            <mat-error>Title must be at least {{ titleMin }} characters</mat-error>
          } @else if (form.controls.title.hasError('maxlength')) {
            <mat-error>Title must be at most {{ titleMax }} characters</mat-error>
          } @else if (form.controls.title.hasError('server')) {
            <mat-error>{{ form.controls.title.getError('server') }}</mat-error>
          }
        </mat-form-field>

        <div class="row">
          <mat-form-field appearance="outline">
            <mat-label>Priority</mat-label>
            <mat-select formControlName="priority" data-testid="incident-priority">
              @for (p of priorities; track p) {
                <mat-option [value]="p">{{ p }} {{ priorityLabel[p] }}</mat-option>
              }
            </mat-select>
            @if (form.controls.priority.hasError('server')) {
              <mat-error>{{ form.controls.priority.getError('server') }}</mat-error>
            }
          </mat-form-field>

          <mat-form-field appearance="outline">
            <mat-label>Category</mat-label>
            <mat-select formControlName="category" data-testid="incident-category">
              @for (c of categories; track c) {
                <mat-option [value]="c">{{ categoryLabel[c] }}</mat-option>
              }
            </mat-select>
            @if (form.controls.category.hasError('server')) {
              <mat-error>{{ form.controls.category.getError('server') }}</mat-error>
            }
          </mat-form-field>
        </div>

        <mat-form-field appearance="outline">
          <mat-label>Description</mat-label>
          <textarea matInput rows="8" formControlName="description" [maxlength]="descriptionMax" data-testid="incident-description"></textarea>
          <mat-hint align="end">{{ form.controls.description.value.length }} / {{ descriptionMax }}</mat-hint>
          @if (form.controls.description.hasError('required')) {
            <mat-error>Description is required</mat-error>
          } @else if (form.controls.description.hasError('maxlength')) {
            <mat-error>Description must be at most {{ descriptionMax }} characters</mat-error>
          } @else if (form.controls.description.hasError('server')) {
            <mat-error>{{ form.controls.description.getError('server') }}</mat-error>
          }
        </mat-form-field>

        @if (formError()) {
          <p class="form-error" role="alert" data-testid="create-error">{{ formError() }}</p>
        }

        <div class="actions">
          <a mat-button routerLink="/incidents">Cancel</a>
          <button mat-flat-button type="submit" [disabled]="saving()" data-testid="incident-submit">
            @if (saving()) {
              <mat-spinner diameter="20" />
            } @else {
              Create incident
            }
          </button>
        </div>
      </form>
    </div>
  `,
  styles: `
    .narrow { max-width: 760px; }
    .form { display: flex; flex-direction: column; gap: 4px; }
    .row { display: grid; grid-template-columns: 1fr 1fr; gap: 16px; }
    .actions { display: flex; justify-content: flex-end; gap: 8px; margin-top: 8px; }
    @media (max-width: 599.98px) { .row { grid-template-columns: 1fr; } }
  `,
})
export class IncidentCreate {
  private readonly fb = inject(FormBuilder).nonNullable;
  private readonly api = inject(IncidentApi);
  private readonly router = inject(Router);
  private readonly toast = inject(ToastService);

  protected readonly priorities = PRIORITIES;
  protected readonly categories = CATEGORIES;
  protected readonly priorityLabel = PRIORITY_LABEL;
  protected readonly categoryLabel = CATEGORY_LABEL;
  protected readonly titleMin = TITLE_MIN;
  protected readonly titleMax = TITLE_MAX;
  protected readonly descriptionMax = DESCRIPTION_MAX;

  protected readonly saving = signal(false);
  protected readonly formError = signal<string | null>(null);

  protected readonly form = this.fb.group({
    title: ['', [Validators.required, Validators.minLength(TITLE_MIN), Validators.maxLength(TITLE_MAX)]],
    description: ['', [Validators.required, Validators.minLength(DESCRIPTION_MIN), Validators.maxLength(DESCRIPTION_MAX)]],
    priority: ['P3' as Priority, Validators.required],
    category: ['SOFTWARE' as Category, Validators.required],
  });

  protected submit(): void {
    const raw = this.form.getRawValue();
    // Blank-only text must fail like the server's "must not be blank".
    // An empty title is "required"; a short non-blank one is "too short".
    const title = raw.title.trim();
    if (!title) this.form.controls.title.setErrors({ required: true });
    else if (title.length < TITLE_MIN) this.form.controls.title.setErrors({ minlength: true });
    if (!raw.description.trim()) this.form.controls.description.setErrors({ required: true });
    if (this.form.invalid) {
      this.form.markAllAsTouched();
      return;
    }
    this.saving.set(true);
    this.formError.set(null);
    this.api
      .create({ ...raw, title: raw.title.trim(), description: raw.description.trim() })
      .subscribe({
        next: (incident) => {
          this.toast.success(`${incident.key} created`);
          void this.router.navigate(['/incidents', incident.id]);
        },
        error: (err: unknown) => {
          this.saving.set(false);
          if (problemOf(err)?.code === 'VALIDATION_FAILED') {
            const rest = applyServerErrors(this.form, err);
            if (rest.length) this.formError.set(rest.join('. '));
          }
          // Any other error is already shown by the global error interceptor.
        },
      });
  }
}

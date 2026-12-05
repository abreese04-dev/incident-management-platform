import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { UserApi } from '../../core/api/user.api';
import { applyServerErrors, problemOf } from '../../core/http/problem';
import { ROLES, ROLE_LABEL, Role, UserDto } from '../../core/models';

@Component({
  selector: 'app-create-user-dialog',
  imports: [ReactiveFormsModule, MatButtonModule, MatDialogModule, MatFormFieldModule, MatInputModule, MatSelectModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>Create user</h2>
    <form [formGroup]="form" (ngSubmit)="submit()" novalidate>
      <mat-dialog-content class="content">
        <mat-form-field appearance="outline">
          <mat-label>Full name</mat-label>
          <input matInput formControlName="fullName" data-testid="user-name" />
          @if (form.controls.fullName.hasError('required')) {
            <mat-error>Full name is required</mat-error>
          } @else if (form.controls.fullName.hasError('server')) {
            <mat-error>{{ form.controls.fullName.getError('server') }}</mat-error>
          }
        </mat-form-field>
        <mat-form-field appearance="outline">
          <mat-label>Email</mat-label>
          <input matInput type="email" formControlName="email" data-testid="user-email" />
          @if (form.controls.email.hasError('required')) {
            <mat-error>Email is required</mat-error>
          } @else if (form.controls.email.hasError('email')) {
            <mat-error>Enter a valid email address</mat-error>
          } @else if (form.controls.email.hasError('server')) {
            <mat-error>{{ form.controls.email.getError('server') }}</mat-error>
          }
        </mat-form-field>
        <mat-form-field appearance="outline">
          <mat-label>Initial password</mat-label>
          <input matInput type="password" formControlName="password" autocomplete="new-password" data-testid="user-password" />
          <mat-hint>8 to 72 characters</mat-hint>
          @if (form.controls.password.hasError('required')) {
            <mat-error>Password is required</mat-error>
          } @else if (form.controls.password.hasError('minlength')) {
            <mat-error>Password must be at least 8 characters</mat-error>
          } @else if (form.controls.password.hasError('maxlength')) {
            <mat-error>Password must be at most 72 characters</mat-error>
          } @else if (form.controls.password.hasError('server')) {
            <mat-error>{{ form.controls.password.getError('server') }}</mat-error>
          }
        </mat-form-field>
        <mat-form-field appearance="outline">
          <mat-label>Role</mat-label>
          <mat-select formControlName="role" data-testid="user-role-select">
            @for (r of roles; track r) {
              <mat-option [value]="r">{{ roleLabel[r] }}</mat-option>
            }
          </mat-select>
        </mat-form-field>
        @if (error()) {
          <p class="form-error" role="alert">{{ error() }}</p>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <button mat-button type="button" mat-dialog-close>Cancel</button>
        <button mat-flat-button type="submit" [disabled]="saving()" data-testid="user-submit">Create</button>
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    .content { display: flex; flex-direction: column; gap: 4px; min-width: min(420px, 80vw); padding-top: 8px !important; }
  `,
})
export class CreateUserDialog {
  private readonly fb = inject(FormBuilder).nonNullable;
  private readonly api = inject(UserApi);
  private readonly ref = inject<MatDialogRef<CreateUserDialog, UserDto>>(MatDialogRef);

  protected readonly roles = ROLES;
  protected readonly roleLabel = ROLE_LABEL;
  protected readonly saving = signal(false);
  protected readonly error = signal<string | null>(null);

  protected readonly form = this.fb.group({
    fullName: ['', Validators.required],
    email: ['', [Validators.required, Validators.email]],
    password: ['', [Validators.required, Validators.minLength(8), Validators.maxLength(72)]],
    role: ['AGENT' as Role, Validators.required],
  });

  protected submit(): void {
    if (this.form.invalid) {
      this.form.markAllAsTouched();
      return;
    }
    this.saving.set(true);
    this.error.set(null);
    const v = this.form.getRawValue();
    this.api.create({ ...v, email: v.email.trim(), fullName: v.fullName.trim() }).subscribe({
      next: (user) => this.ref.close(user),
      error: (err: unknown) => {
        this.saving.set(false);
        const code = problemOf(err)?.code;
        if (code === 'EMAIL_TAKEN') {
          this.form.controls.email.setErrors({ server: 'This email is already in use' });
        } else if (code === 'VALIDATION_FAILED') {
          const rest = applyServerErrors(this.form, err);
          if (rest.length) this.error.set(rest.join('. '));
        }
        // Other errors are shown by the global interceptor.
      },
    });
  }
}

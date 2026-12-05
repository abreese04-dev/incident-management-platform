import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { Router, RouterLink } from '@angular/router';
import { switchMap } from 'rxjs';
import { AuthStore } from '../../core/auth/auth.store';
import {
  TOO_MANY_ATTEMPTS_MESSAGE,
  applyServerErrors,
  isTooManyRequests,
  messageOf,
  problemOf,
} from '../../core/http/problem';

@Component({
  selector: 'app-register',
  imports: [
    ReactiveFormsModule,
    RouterLink,
    MatButtonModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    MatProgressSpinnerModule,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: './auth-layout.scss',
  template: `
    <main class="card">
      <div class="brand"><mat-icon aria-hidden="true">support_agent</mat-icon> IMS</div>
      <h1>Create account</h1>
      <p class="lead muted">New accounts are requesters. Staff roles are assigned by an admin.</p>

      <form [formGroup]="form" (ngSubmit)="submit()" novalidate>
        <mat-form-field appearance="outline">
          <mat-label>Full name</mat-label>
          <input matInput formControlName="fullName" autocomplete="name" data-testid="register-name" />
          @if (form.controls.fullName.hasError('required')) {
            <mat-error>Full name is required</mat-error>
          } @else if (form.controls.fullName.hasError('server')) {
            <mat-error>{{ form.controls.fullName.getError('server') }}</mat-error>
          }
        </mat-form-field>

        <mat-form-field appearance="outline">
          <mat-label>Email</mat-label>
          <input matInput type="email" formControlName="email" autocomplete="email" data-testid="register-email" />
          @if (form.controls.email.hasError('required')) {
            <mat-error>Email is required</mat-error>
          } @else if (form.controls.email.hasError('email')) {
            <mat-error>Enter a valid email address</mat-error>
          } @else if (form.controls.email.hasError('server')) {
            <mat-error>{{ form.controls.email.getError('server') }}</mat-error>
          }
        </mat-form-field>

        <mat-form-field appearance="outline">
          <mat-label>Password</mat-label>
          <input matInput type="password" formControlName="password" autocomplete="new-password" data-testid="register-password" />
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

        @if (error()) {
          <p class="form-error" role="alert" data-testid="register-error">{{ error() }}</p>
        }

        <button mat-flat-button class="submit" type="submit" [disabled]="loading()" data-testid="register-submit">
          @if (loading()) {
            <mat-spinner diameter="20" />
          } @else {
            Create account
          }
        </button>
      </form>
      <p class="alt">Already registered? <a routerLink="/login">Sign in</a></p>
    </main>
  `,
})
export class Register {
  private readonly fb = inject(FormBuilder).nonNullable;
  private readonly auth = inject(AuthStore);
  private readonly router = inject(Router);

  protected readonly loading = signal(false);
  protected readonly error = signal<string | null>(null);

  protected readonly form = this.fb.group({
    fullName: ['', [Validators.required, Validators.maxLength(120)]],
    email: ['', [Validators.required, Validators.email]],
    password: ['', [Validators.required, Validators.minLength(8), Validators.maxLength(72)]],
  });

  protected submit(): void {
    if (this.form.invalid) {
      this.form.markAllAsTouched();
      return;
    }
    const { fullName, email, password } = this.form.getRawValue();
    this.loading.set(true);
    this.error.set(null);
    this.auth
      .register(email.trim(), password, fullName.trim())
      .pipe(switchMap(() => this.auth.login(email.trim(), password)))
      .subscribe({
        next: (user) => void this.router.navigateByUrl(this.auth.landingUrl(user.role)),
        error: (err: unknown) => {
          this.loading.set(false);
          const code = problemOf(err)?.code;
          if (isTooManyRequests(err)) {
            this.error.set(TOO_MANY_ATTEMPTS_MESSAGE);
          } else if (code === 'EMAIL_TAKEN') {
            this.form.controls.email.setErrors({ server: 'An account with this email already exists' });
          } else if (code === 'VALIDATION_FAILED') {
            const rest = applyServerErrors(this.form, err);
            if (rest.length) this.error.set(rest.join('. '));
          } else {
            this.error.set(messageOf(err));
          }
        },
      });
  }
}

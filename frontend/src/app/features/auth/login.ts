import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { HttpErrorResponse } from '@angular/common/http';
import { AuthStore } from '../../core/auth/auth.store';
import { TOO_MANY_ATTEMPTS_MESSAGE, isTooManyRequests, messageOf } from '../../core/http/problem';

export const DEMO_PASSWORD = 'Demo123!';
export const DEMO_ACCOUNTS = [
  { label: 'Admin', email: 'admin@ims.dev', testId: 'demo-admin' },
  { label: 'Agent', email: 'alex.agent@ims.dev', testId: 'demo-agent' },
  { label: 'Requester', email: 'riley@ims.dev', testId: 'demo-requester' },
] as const;

/** Only follow same-app relative return URLs (guards against open redirects). */
export function safeReturnUrl(url: string | null | undefined): string | null {
  return url && url.startsWith('/') && !url.startsWith('//') && !url.startsWith('/login') ? url : null;
}

@Component({
  selector: 'app-login',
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
      <h1>Sign in</h1>
      <p class="lead muted">IT incident and support management</p>

      <form [formGroup]="form" (ngSubmit)="submit()" novalidate>
        <mat-form-field appearance="outline">
          <mat-label>Email</mat-label>
          <input matInput type="email" formControlName="email" autocomplete="username" data-testid="login-email" />
          @if (form.controls.email.hasError('required')) {
            <mat-error>Email is required</mat-error>
          } @else if (form.controls.email.hasError('email')) {
            <mat-error>Enter a valid email address</mat-error>
          }
        </mat-form-field>

        <mat-form-field appearance="outline">
          <mat-label>Password</mat-label>
          <input
            matInput
            [type]="showPassword() ? 'text' : 'password'"
            formControlName="password"
            autocomplete="current-password"
            data-testid="login-password"
          />
          <button
            mat-icon-button
            matSuffix
            type="button"
            (click)="showPassword.set(!showPassword())"
            [attr.aria-label]="showPassword() ? 'Hide password' : 'Show password'"
            [attr.aria-pressed]="showPassword()"
          >
            <mat-icon aria-hidden="true">{{ showPassword() ? 'visibility_off' : 'visibility' }}</mat-icon>
          </button>
          @if (form.controls.password.hasError('required')) {
            <mat-error>Password is required</mat-error>
          }
        </mat-form-field>

        @if (error()) {
          <p class="form-error" role="alert" data-testid="login-error">{{ error() }}</p>
        }

        <button mat-flat-button class="submit" type="submit" [disabled]="loading()" data-testid="login-submit">
          @if (loading()) {
            <mat-spinner diameter="20" />
          } @else {
            Sign in
          }
        </button>
      </form>

      <p class="alt">No account? <a routerLink="/register" data-testid="goto-register">Create one</a></p>

      <section class="demo" aria-labelledby="demo-title">
        <h2 id="demo-title">Demo accounts</h2>
        <p class="muted">This is a public demo. Click to fill the form (password {{ demoPassword }}).</p>
        <div class="buttons">
          @for (acc of demoAccounts; track acc.email) {
            <button mat-stroked-button type="button" (click)="fill(acc.email)" [attr.data-testid]="acc.testId">
              {{ acc.label }}
            </button>
          }
        </div>
      </section>
    </main>
  `,
})
export class Login {
  private readonly fb = inject(FormBuilder).nonNullable;
  private readonly auth = inject(AuthStore);
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);

  protected readonly demoAccounts = DEMO_ACCOUNTS;
  protected readonly demoPassword = DEMO_PASSWORD;
  protected readonly loading = signal(false);
  protected readonly error = signal<string | null>(null);
  protected readonly showPassword = signal(false);

  protected readonly form = this.fb.group({
    email: ['', [Validators.required, Validators.email]],
    password: ['', Validators.required],
  });

  protected fill(email: string): void {
    this.form.setValue({ email, password: DEMO_PASSWORD });
    this.error.set(null);
  }

  protected submit(): void {
    if (this.form.invalid) {
      this.form.markAllAsTouched();
      return;
    }
    const { email, password } = this.form.getRawValue();
    this.loading.set(true);
    this.error.set(null);
    this.auth.login(email.trim(), password).subscribe({
      next: (user) => {
        const target = safeReturnUrl(this.route.snapshot.queryParamMap.get('returnUrl')) ?? this.auth.landingUrl(user.role);
        void this.router.navigateByUrl(target);
      },
      error: (err: unknown) => {
        this.loading.set(false);
        if (isTooManyRequests(err)) {
          this.error.set(TOO_MANY_ATTEMPTS_MESSAGE);
        } else if (err instanceof HttpErrorResponse && err.status === 401) {
          this.error.set('Invalid email or password.');
        } else {
          this.error.set(messageOf(err, 'Could not sign in. Please try again.'));
        }
      },
    });
  }
}

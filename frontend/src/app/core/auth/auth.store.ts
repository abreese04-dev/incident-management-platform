import { Injectable, computed, inject, signal } from '@angular/core';
import { Router } from '@angular/router';
import { Observable, catchError, finalize, firstValueFrom, map, of, shareReplay, tap } from 'rxjs';
import { AuthApi } from '../api/auth.api';
import { AuthResponse, Role, UserDto, isStaffRole } from '../models';

/** Refresh slightly before the token really expires so a request never races the expiry. */
const EXPIRY_SKEW_MS = 30_000;

/**
 * Session state. The access token lives ONLY in this signal (ADR 3): never in
 * localStorage/sessionStorage. A page reload restores the session through the
 * HttpOnly refresh cookie (`restore()`, run by an app initializer).
 */
@Injectable({ providedIn: 'root' })
export class AuthStore {
  private readonly api = inject(AuthApi);
  private readonly router = inject(Router);

  private readonly _token = signal<string | null>(null);
  private readonly _user = signal<UserDto | null>(null);
  private readonly _initialized = signal(false);
  private tokenExpiresAt = 0;
  private refreshInFlight: Observable<string> | null = null;

  readonly token = this._token.asReadonly();
  readonly user = this._user.asReadonly();
  readonly initialized = this._initialized.asReadonly();
  readonly isAuthenticated = computed(() => this._token() !== null && this._user() !== null);
  readonly role = computed<Role | null>(() => this._user()?.role ?? null);
  readonly isStaff = computed(() => isStaffRole(this.role()));
  readonly isAdmin = computed(() => this.role() === 'ADMIN');
  readonly userId = computed(() => this._user()?.id ?? null);

  /** Where a user lands by default: staff see the dashboard, requesters their incidents. */
  landingUrl(role: Role | null = this.role()): string {
    return isStaffRole(role) ? '/dashboard' : '/incidents';
  }

  login(email: string, password: string): Observable<UserDto> {
    return this.api.login(email, password).pipe(
      tap((res) => this.applySession(res)),
      map((res) => res.user),
    );
  }

  register(email: string, password: string, fullName: string): Observable<UserDto> {
    return this.api.register({ email, password, fullName });
  }

  /**
   * Single-flight refresh: concurrent callers share one in-flight request.
   * Emits the new access token, errors when the refresh cookie is not valid.
   */
  refresh(): Observable<string> {
    if (!this.refreshInFlight) {
      this.refreshInFlight = this.api.refresh().pipe(
        tap((res) => this.applySession(res)),
        map((res) => res.accessToken),
        finalize(() => (this.refreshInFlight = null)),
        shareReplay({ bufferSize: 1, refCount: false }),
      );
    }
    return this.refreshInFlight;
  }

  /** Returns a token that is valid for at least a few more seconds (refreshing if needed), or null. */
  async ensureFreshToken(): Promise<string | null> {
    const token = this._token();
    if (token && Date.now() < this.tokenExpiresAt - EXPIRY_SKEW_MS) {
      return token;
    }
    try {
      return await firstValueFrom(this.refresh());
    } catch {
      return null;
    }
  }

  /** Called once at startup. Never throws: no cookie simply means "logged out". */
  async restore(): Promise<void> {
    try {
      await firstValueFrom(this.refresh().pipe(catchError(() => of(null))));
    } finally {
      this._initialized.set(true);
    }
  }

  /** User initiated logout: revoke server side (best effort), clear state, go to /login. */
  logout(): void {
    this.api.logout().pipe(catchError(() => of(undefined))).subscribe();
    this.clearSession();
    void this.router.navigate(['/login']);
  }

  /** The session is gone (refresh failed): clear state and go to /login?returnUrl=. */
  expireSession(): void {
    const wasAuthenticated = this.isAuthenticated();
    this.clearSession();
    if (wasAuthenticated || !this.router.url.startsWith('/login')) {
      const returnUrl = this.router.url;
      void this.router.navigate(['/login'], {
        queryParams: returnUrl && returnUrl !== '/' && !returnUrl.startsWith('/login') ? { returnUrl } : {},
      });
    }
  }

  private applySession(res: AuthResponse): void {
    this.tokenExpiresAt = Date.now() + res.expiresIn * 1000;
    this._token.set(res.accessToken);
    this._user.set(res.user);
  }

  private clearSession(): void {
    this.tokenExpiresAt = 0;
    this._token.set(null);
    this._user.set(null);
  }
}

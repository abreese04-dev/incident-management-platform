import { TestBed } from '@angular/core/testing';
import { provideRouter, Router } from '@angular/router';
import { Subject, of, throwError } from 'rxjs';
import { authResponse } from '../../../testing/fixtures';
import { AuthApi } from '../api/auth.api';
import { AuthResponse } from '../models';
import { AuthStore } from './auth.store';

describe('AuthStore', () => {
  let api: { login: any; refresh: any; logout: any; register: any };
  let store: AuthStore;
  let router: Router;

  beforeEach(() => {
    api = { login: vi.fn(), refresh: vi.fn(), logout: vi.fn(() => of(undefined)), register: vi.fn() };
    TestBed.configureTestingModule({
      providers: [{ provide: AuthApi, useValue: api }, provideRouter([{ path: 'login', children: [] }])],
    });
    store = TestBed.inject(AuthStore);
    router = TestBed.inject(Router);
  });

  it('starts logged out', () => {
    expect(store.isAuthenticated()).toBe(false);
    expect(store.token()).toBeNull();
    expect(store.role()).toBeNull();
  });

  it('login keeps the token and user in memory and derives role flags', () => {
    api.login.mockReturnValue(of(authResponse('tok-a', 'ADMIN')));
    let result: unknown;
    store.login('admin@ims.dev', 'pw').subscribe((u) => (result = u));

    expect(api.login).toHaveBeenCalledWith('admin@ims.dev', 'pw');
    expect(store.token()).toBe('tok-a');
    expect(store.isAuthenticated()).toBe(true);
    expect(store.isAdmin()).toBe(true);
    expect(store.isStaff()).toBe(true);
    expect((result as { role: string }).role).toBe('ADMIN');
  });

  it('never persists the access token in web storage (ADR 3)', () => {
    api.login.mockReturnValue(of(authResponse('secret-token')));
    store.login('a', 'b').subscribe();

    const dump = JSON.stringify({ ...localStorage }) + JSON.stringify({ ...sessionStorage });
    expect(dump).not.toContain('secret-token');
  });

  it('requesters are not staff and land on /incidents; staff land on /dashboard', () => {
    api.login.mockReturnValue(of(authResponse('t', 'REQUESTER')));
    store.login('r', 'p').subscribe();
    expect(store.isStaff()).toBe(false);
    expect(store.landingUrl()).toBe('/incidents');
    expect(store.landingUrl('AGENT')).toBe('/dashboard');
    expect(store.landingUrl('ADMIN')).toBe('/dashboard');
  });

  it('logout revokes server side, clears the session and navigates to /login', async () => {
    api.login.mockReturnValue(of(authResponse('tok-a')));
    store.login('a', 'b').subscribe();
    const navigate = vi.spyOn(router, 'navigate');

    store.logout();

    expect(api.logout).toHaveBeenCalledTimes(1);
    expect(store.token()).toBeNull();
    expect(store.user()).toBeNull();
    expect(store.isAuthenticated()).toBe(false);
    expect(navigate).toHaveBeenCalledWith(['/login']);
  });

  it('logout still clears the session when the server call fails', () => {
    api.login.mockReturnValue(of(authResponse('tok-a')));
    api.logout.mockReturnValue(throwError(() => new Error('offline')));
    store.login('a', 'b').subscribe();

    store.logout();

    expect(store.isAuthenticated()).toBe(false);
  });

  it('restore() uses the refresh cookie to rebuild the session', async () => {
    api.refresh.mockReturnValue(of(authResponse('tok-restored', 'AGENT')));

    await store.restore();

    expect(api.refresh).toHaveBeenCalledTimes(1);
    expect(store.token()).toBe('tok-restored');
    expect(store.isAuthenticated()).toBe(true);
    expect(store.initialized()).toBe(true);
  });

  it('restore() without a valid cookie stays logged out and does not throw', async () => {
    api.refresh.mockReturnValue(throwError(() => ({ status: 401 })));

    await expect(store.restore()).resolves.toBeUndefined();

    expect(store.isAuthenticated()).toBe(false);
    expect(store.initialized()).toBe(true);
  });

  it('concurrent refresh() calls share a single request', () => {
    const inflight = new Subject<AuthResponse>();
    api.refresh.mockReturnValue(inflight);
    const tokens: string[] = [];
    store.refresh().subscribe((t) => tokens.push(t));
    store.refresh().subscribe((t) => tokens.push(t));

    expect(api.refresh).toHaveBeenCalledTimes(1);
    inflight.next(authResponse('tok-2'));
    inflight.complete();
    expect(tokens).toEqual(['tok-2', 'tok-2']);

    // once settled, the next refresh starts a new request
    api.refresh.mockReturnValue(of(authResponse('tok-3')));
    store.refresh().subscribe();
    expect(api.refresh).toHaveBeenCalledTimes(2);
  });

  it('ensureFreshToken() returns the current token while it is valid and refreshes near expiry', async () => {
    api.login.mockReturnValue(of(authResponse('tok-1', 'AGENT', 900)));
    store.login('a', 'b').subscribe();
    expect(await store.ensureFreshToken()).toBe('tok-1');
    expect(api.refresh).not.toHaveBeenCalled();

    api.login.mockReturnValue(of(authResponse('tok-short', 'AGENT', 10)));
    store.login('a', 'b').subscribe();
    api.refresh.mockReturnValue(of(authResponse('tok-new', 'AGENT', 900)));
    expect(await store.ensureFreshToken()).toBe('tok-new');
  });
});

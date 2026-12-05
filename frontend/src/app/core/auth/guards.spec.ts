import { TestBed } from '@angular/core/testing';
import { ActivatedRouteSnapshot, Router, RouterStateSnapshot, UrlTree, provideRouter } from '@angular/router';
import { of } from 'rxjs';
import { authResponse } from '../../../testing/fixtures';
import { AuthApi } from '../api/auth.api';
import { Role } from '../models';
import { AuthStore } from './auth.store';
import { authGuard, guestGuard, roleGuard } from './guards';

describe('guards', () => {
  let store: AuthStore;
  let router: Router;
  const route = {} as ActivatedRouteSnapshot;
  const state = (url: string) => ({ url }) as RouterStateSnapshot;

  const run = (guard: () => unknown) => TestBed.runInInjectionContext(guard);
  const url = (result: unknown) => router.serializeUrl(result as UrlTree);

  function signIn(role: Role): void {
    TestBed.inject(AuthApi).login = () => of(authResponse('t', role));
    store.login('x', 'y').subscribe();
  }

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideRouter([]), { provide: AuthApi, useValue: {} }],
    });
    store = TestBed.inject(AuthStore);
    router = TestBed.inject(Router);
  });

  describe('roleGuard', () => {
    it('allows a user whose role is listed', () => {
      signIn('ADMIN');
      expect(run(() => roleGuard(['ADMIN'])(route, state('/admin/users')))).toBe(true);
    });

    it('redirects a requester away from staff pages to their landing page', () => {
      signIn('REQUESTER');
      const result = run(() => roleGuard(['ADMIN', 'AGENT'])(route, state('/dashboard')));
      expect(url(result)).toBe('/incidents');
    });

    it('redirects an agent away from admin pages to the dashboard', () => {
      signIn('AGENT');
      const result = run(() => roleGuard(['ADMIN'])(route, state('/admin/users')));
      expect(url(result)).toBe('/dashboard');
    });

    it('redirects an anonymous user to /login', () => {
      const result = run(() => roleGuard(['ADMIN'])(route, state('/admin/users')));
      expect(url(result)).toBe('/login');
    });
  });

  describe('authGuard', () => {
    it('lets authenticated users through', () => {
      signIn('AGENT');
      expect(run(() => authGuard(route, state('/incidents')))).toBe(true);
    });

    it('sends anonymous users to /login with the returnUrl', () => {
      const result = run(() => authGuard(route, state('/incidents/5?tab=history')));
      expect(url(result)).toBe('/login?returnUrl=%2Fincidents%2F5%3Ftab%3Dhistory');
    });
  });

  describe('guestGuard', () => {
    it('bounces signed-in users from /login to their landing page', () => {
      signIn('REQUESTER');
      expect(url(run(() => guestGuard(route, state('/login'))))).toBe('/incidents');
    });

    it('allows anonymous users', () => {
      expect(run(() => guestGuard(route, state('/login')))).toBe(true);
    });
  });
});

import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { Role } from '../models';
import { AuthStore } from './auth.store';

/** Requires a signed-in user, otherwise redirects to /login?returnUrl=. */
export const authGuard: CanActivateFn = (_route, state) => {
  const auth = inject(AuthStore);
  const router = inject(Router);
  if (auth.isAuthenticated()) return true;
  return router.createUrlTree(['/login'], {
    queryParams: state.url && state.url !== '/' ? { returnUrl: state.url } : {},
  });
};

/** Allows only the given roles; everyone else goes to their own landing page. */
export const roleGuard =
  (roles: readonly Role[]): CanActivateFn =>
  () => {
    const auth = inject(AuthStore);
    const router = inject(Router);
    const role = auth.role();
    if (role && roles.includes(role)) return true;
    return router.parseUrl(role ? auth.landingUrl(role) : '/login');
  };

/** Keeps signed-in users away from /login and /register. */
export const guestGuard: CanActivateFn = () => {
  const auth = inject(AuthStore);
  const router = inject(Router);
  return auth.isAuthenticated() ? router.parseUrl(auth.landingUrl()) : true;
};

/** Used on the empty path: sends the user to their default landing page. */
export const landingGuard: CanActivateFn = () => {
  const auth = inject(AuthStore);
  return inject(Router).parseUrl(auth.landingUrl());
};

import { HttpErrorResponse, HttpInterceptorFn, HttpRequest } from '@angular/common/http';
import { inject } from '@angular/core';
import { catchError, switchMap, throwError } from 'rxjs';
import { AuthStore } from '../auth/auth.store';

/** Endpoints that never carry a Bearer token and never trigger a refresh-and-retry. */
const AUTH_ENDPOINT = /^\/api\/auth\/(login|register|refresh|logout)(\/|\?|$)/;

function isApiCall(req: HttpRequest<unknown>): boolean {
  return req.url.startsWith('/api/');
}

export function isAuthEndpoint(url: string): boolean {
  return AUTH_ENDPOINT.test(url);
}

/**
 * Adds the Bearer header; on a 401 from a non-auth endpoint performs ONE
 * single-flight refresh (concurrent 401s share it via AuthStore.refresh) and
 * retries the request. If the refresh fails the session is dropped and the
 * user is sent to /login?returnUrl=.
 */
export const authInterceptor: HttpInterceptorFn = (req, next) => {
  const auth = inject(AuthStore);
  const eligible = isApiCall(req) && !isAuthEndpoint(req.url);

  const withToken = (token: string | null) =>
    eligible && token ? req.clone({ setHeaders: { Authorization: `Bearer ${token}` } }) : req;

  return next(withToken(auth.token())).pipe(
    catchError((err: unknown) => {
      if (!(eligible && err instanceof HttpErrorResponse && err.status === 401)) {
        return throwError(() => err);
      }
      return auth.refresh().pipe(
        catchError(() => {
          auth.expireSession();
          return throwError(() => err);
        }),
        switchMap((token) => next(withToken(token))),
      );
    }),
  );
};

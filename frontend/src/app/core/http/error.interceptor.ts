import { HttpErrorResponse, HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';
import { catchError, throwError } from 'rxjs';
import { ToastService } from '../toast.service';
import { isAuthEndpoint } from './auth.interceptor';
import { SKIP_ERROR_TOAST, messageOf, problemOf } from './problem';

/**
 * Global handler: shows ProblemDetail `detail` (fallback `title`) in a snackbar
 * for HTTP errors that nobody else owns. Skipped for:
 *  - auth endpoints (the login/register forms show their own errors)
 *  - 401 (the auth interceptor refreshes or redirects)
 *  - 400 VALIDATION_FAILED (forms render field errors inline)
 *  - 409 STALE_VERSION (the incident detail shows a dedicated message and reloads)
 *  - requests that opt out through SKIP_ERROR_TOAST
 */
export const errorInterceptor: HttpInterceptorFn = (req, next) => {
  const toast = inject(ToastService);
  return next(req).pipe(
    catchError((err: unknown) => {
      if (err instanceof HttpErrorResponse && !req.context.get(SKIP_ERROR_TOAST)) {
        const code = problemOf(err)?.code;
        const silent =
          isAuthEndpoint(req.url) ||
          err.status === 401 ||
          code === 'VALIDATION_FAILED' ||
          code === 'STALE_VERSION';
        if (!silent) toast.error(messageOf(err));
      }
      return throwError(() => err);
    }),
  );
};

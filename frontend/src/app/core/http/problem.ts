import { HttpContextToken, HttpErrorResponse } from '@angular/common/http';
import { AbstractControl, FormGroup } from '@angular/forms';
import { ProblemDetail } from '../models';

/** Set on a request to stop the global error interceptor from showing a snackbar. */
export const SKIP_ERROR_TOAST = new HttpContextToken<boolean>(() => false);

/** Extracts the ProblemDetail body from an error, if the server sent one. */
export function problemOf(err: unknown): ProblemDetail | null {
  if (err instanceof HttpErrorResponse && err.error && typeof err.error === 'object') {
    return err.error as ProblemDetail;
  }
  return null;
}

/** Human readable message for any error: ProblemDetail detail, then title, then a fallback. */
export function messageOf(err: unknown, fallback = 'Something went wrong. Please try again.'): string {
  if (err instanceof HttpErrorResponse) {
    if (err.status === 0) return 'Cannot reach the server. Check your connection.';
    const p = problemOf(err);
    if (p?.detail) return p.detail;
    if (p?.title) return p.title;
  }
  return fallback;
}

/** Shown instead of a generic error when sign-in or registration is rate limited (HTTP 429). */
export const TOO_MANY_ATTEMPTS_MESSAGE = 'Too many attempts. Please wait a minute and try again.';

export function isTooManyRequests(err: unknown): boolean {
  return err instanceof HttpErrorResponse && err.status === 429;
}

export function isStaleVersion(err: unknown): boolean {
  return err instanceof HttpErrorResponse && err.status === 409 && problemOf(err)?.code === 'STALE_VERSION';
}

/**
 * Maps `errors[]` from a 400 VALIDATION_FAILED onto form controls (by field name).
 * Returns the messages that matched no control so the caller can show them in a summary.
 */
export function applyServerErrors(form: FormGroup, err: unknown): string[] {
  const problem = problemOf(err);
  const unmatched: string[] = [];
  for (const fe of problem?.errors ?? []) {
    const control: AbstractControl | null = form.get(fe.field);
    if (control) {
      control.setErrors({ ...(control.errors ?? {}), server: fe.message });
      control.markAsTouched();
    } else {
      unmatched.push(`${fe.field}: ${fe.message}`);
    }
  }
  if (!problem?.errors?.length && problem?.detail) unmatched.push(problem.detail);
  return unmatched;
}

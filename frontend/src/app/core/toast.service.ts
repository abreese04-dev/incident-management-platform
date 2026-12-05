import { Injectable, inject } from '@angular/core';
import { MatSnackBar } from '@angular/material/snack-bar';

/** Thin wrapper over MatSnackBar so the whole app has one notification surface. */
@Injectable({ providedIn: 'root' })
export class ToastService {
  private readonly snackBar = inject(MatSnackBar);

  info(message: string, duration = 4000): void {
    this.snackBar.open(message, 'Dismiss', { duration });
  }

  /** Snackbar with a custom action button (e.g. "View" on a push notification). */
  withAction(message: string, actionLabel: string, onAction: () => void): void {
    this.snackBar.open(message, actionLabel, { duration: 6000 }).onAction().subscribe(onAction);
  }

  success(message: string): void {
    this.info(message, 3000);
  }

  error(message: string): void {
    this.snackBar.open(message, 'Dismiss', { duration: 7000, panelClass: 'snack-error' });
  }
}

import { DestroyRef, Injectable, inject, signal } from '@angular/core';

/** A coarse "now" signal (ticks every 30s) so countdowns and relative times stay fresh. */
@Injectable({ providedIn: 'root' })
export class ClockService {
  private readonly _now = signal(Date.now());
  readonly now = this._now.asReadonly();

  constructor() {
    const id = setInterval(() => this._now.set(Date.now()), 30_000);
    inject(DestroyRef).onDestroy(() => clearInterval(id));
  }
}

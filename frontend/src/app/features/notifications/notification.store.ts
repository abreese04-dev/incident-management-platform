import { Injectable, effect, inject, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Router } from '@angular/router';
import { catchError, of } from 'rxjs';
import { NotificationApi } from '../../core/api/notification.api';
import { AuthStore } from '../../core/auth/auth.store';
import { NotificationDto } from '../../core/models';
import { RealtimeService } from '../../core/realtime/realtime.service';
import { ToastService } from '../../core/toast.service';

/** Unread count + recent list for the bell menu. Pushes arrive via RealtimeService. */
@Injectable({ providedIn: 'root' })
export class NotificationStore {
  private readonly api = inject(NotificationApi);
  private readonly auth = inject(AuthStore);
  private readonly realtime = inject(RealtimeService);
  private readonly toast = inject(ToastService);
  private readonly router = inject(Router);

  private readonly _unreadCount = signal(0);
  private readonly _items = signal<NotificationDto[]>([]);
  private readonly _loading = signal(false);

  readonly unreadCount = this._unreadCount.asReadonly();
  readonly items = this._items.asReadonly();
  readonly loading = this._loading.asReadonly();

  constructor() {
    effect(() => {
      const userId = this.auth.userId();
      untracked(() => {
        if (userId === null) {
          this._unreadCount.set(0);
          this._items.set([]);
        } else {
          this.refreshUnreadCount();
        }
      });
    });
    this.realtime.notifications$.pipe(takeUntilDestroyed()).subscribe((n) => this.onPush(n));
  }

  refreshUnreadCount(): void {
    this.api
      .unreadCount()
      .pipe(catchError(() => of({ count: this._unreadCount() })))
      .subscribe((r) => this._unreadCount.set(r.count));
  }

  loadRecent(size = 10): void {
    this._loading.set(true);
    this.api
      .list({ size })
      .pipe(catchError(() => of(null)))
      .subscribe((page) => {
        if (page) this._items.set(page.content);
        this._loading.set(false);
      });
  }

  markRead(n: NotificationDto): void {
    if (n.read) return;
    this._items.update((list) => list.map((x) => (x.id === n.id ? { ...x, read: true } : x)));
    this._unreadCount.update((c) => Math.max(0, c - 1));
    this.api.markRead(n.id).subscribe({ error: () => this.refreshUnreadCount() });
  }

  markAllRead(): void {
    this._items.update((list) => list.map((x) => ({ ...x, read: true })));
    this._unreadCount.set(0);
    this.api.markAllRead().subscribe({ error: () => this.refreshUnreadCount() });
  }

  open(n: NotificationDto): void {
    this.markRead(n);
    if (n.incidentId !== null) void this.router.navigate(['/incidents', n.incidentId]);
  }

  private onPush(n: NotificationDto): void {
    this._items.update((list) => (list.some((x) => x.id === n.id) ? list : [n, ...list].slice(0, 50)));
    if (!n.read) this._unreadCount.update((c) => c + 1);
    if (n.incidentId !== null) {
      this.toast.withAction(n.message, 'View', () => this.open(n));
    } else {
      this.toast.info(n.message);
    }
  }
}

import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatPaginatorModule, PageEvent } from '@angular/material/paginator';
import { NotificationApi } from '../../core/api/notification.api';
import { NotificationDto } from '../../core/models';
import { EmptyState } from '../../shared/empty-state';
import { PageHeader } from '../../shared/page-header';
import { RelativeTimePipe } from '../../shared/relative-time.pipe';
import { NotificationStore } from './notification.store';

const ICONS: Record<NotificationDto['type'], string> = {
  ASSIGNED: 'person_add',
  STATUS_CHANGED: 'swap_horiz',
  COMMENT_ADDED: 'chat_bubble',
  ESCALATED: 'trending_up',
  SLA_BREACHED: 'alarm',
};

@Component({
  selector: 'app-notifications-page',
  imports: [MatButtonModule, MatIconModule, MatPaginatorModule, EmptyState, PageHeader, RelativeTimePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="page">
      <app-page-header title="Notifications" [subtitle]="store.unreadCount() + ' unread'">
        <button mat-stroked-button type="button" [disabled]="store.unreadCount() === 0" (click)="markAll()">Mark all read</button>
      </app-page-header>

      <section class="surface-card list" [attr.aria-busy]="loading()">
        @if (!loading() && items().length === 0) {
          <app-empty-state icon="notifications_none" title="No notifications" message="You are all caught up." />
        }
        <ul>
          @for (n of items(); track n.id) {
            <li>
              <button type="button" class="row" [class.unread]="!n.read" (click)="open(n)" data-testid="notification-row">
                <mat-icon aria-hidden="true">{{ icons[n.type] }}</mat-icon>
                <span class="text">
                  <span class="msg">{{ n.message }}</span>
                  <span class="muted when">{{ n.createdAt | relativeTime }}</span>
                </span>
                @if (!n.read) {
                  <span class="new">New</span>
                }
              </button>
            </li>
          }
        </ul>
        <mat-paginator [length]="total()" [pageIndex]="pageIndex()" [pageSize]="pageSize()" [pageSizeOptions]="[20, 50]" (page)="onPage($event)" aria-label="Select page of notifications" />
      </section>
    </div>
  `,
  styles: `
    .list { padding: 0; overflow: hidden; }
    ul { list-style: none; margin: 0; padding: 0; }
    .row { display: flex; align-items: center; gap: 12px; width: 100%; padding: 12px 16px; border: 0; border-bottom: 1px solid var(--ims-border); background: transparent; text-align: left; cursor: pointer; font: inherit; color: inherit; }
    .row:hover { background: var(--mat-sys-surface-container-low); }
    .row.unread .msg { font-weight: 600; }
    .text { display: flex; flex-direction: column; flex: 1; min-width: 0; }
    .when { font: var(--mat-sys-body-small); }
    .new { font: var(--mat-sys-label-small); font-weight: 700; padding: 2px 8px; border-radius: 999px; background: var(--mat-sys-primary-container); color: var(--mat-sys-on-primary-container); }
  `,
})
export class NotificationsPage {
  protected readonly store = inject(NotificationStore);
  private readonly api = inject(NotificationApi);

  protected readonly icons = ICONS;
  protected readonly items = signal<NotificationDto[]>([]);
  protected readonly total = signal(0);
  protected readonly pageIndex = signal(0);
  protected readonly pageSize = signal(20);
  protected readonly loading = signal(true);

  constructor() {
    this.load();
  }

  protected open(n: NotificationDto): void {
    this.store.open(n);
    this.items.update((list) => list.map((x) => (x.id === n.id ? { ...x, read: true } : x)));
  }

  protected markAll(): void {
    this.store.markAllRead();
    this.items.update((list) => list.map((x) => ({ ...x, read: true })));
  }

  protected onPage(e: PageEvent): void {
    this.pageIndex.set(e.pageIndex);
    this.pageSize.set(e.pageSize);
    this.load();
  }

  private load(): void {
    this.loading.set(true);
    this.api.list({ page: this.pageIndex(), size: this.pageSize() }).subscribe({
      next: (p) => {
        this.items.set(p.content);
        this.total.set(p.totalElements);
        this.loading.set(false);
      },
      error: () => this.loading.set(false),
    });
  }
}

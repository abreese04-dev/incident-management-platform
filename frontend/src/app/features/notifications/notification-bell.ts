import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatMenuModule } from '@angular/material/menu';
import { RelativeTimePipe } from '../../shared/relative-time.pipe';
import { NotificationStore } from './notification.store';

@Component({
  selector: 'app-notification-bell',
  imports: [MatButtonModule, MatIconModule, MatMenuModule, RouterLink, RelativeTimePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <button
      mat-icon-button
      type="button"
      class="bell"
      [matMenuTriggerFor]="menu"
      (menuOpened)="store.loadRecent()"
      [attr.aria-label]="
        store.unreadCount() > 0 ? 'Notifications, ' + store.unreadCount() + ' unread' : 'Notifications'
      "
      data-testid="notification-bell"
    >
      <mat-icon aria-hidden="true">notifications</mat-icon>
      @if (store.unreadCount() > 0) {
        <span class="badge" data-testid="notification-badge" aria-hidden="true">{{
          store.unreadCount() > 99 ? '99+' : store.unreadCount()
        }}</span>
      }
    </button>

    <mat-menu #menu="matMenu" class="notification-menu" xPosition="before">
      <div class="menu-head" (click)="$event.stopPropagation()" (keydown)="$event.stopPropagation()">
        <strong>Notifications</strong>
        <button
          mat-button
          type="button"
          [disabled]="store.unreadCount() === 0"
          (click)="store.markAllRead()"
          data-testid="notification-mark-all"
        >
          Mark all read
        </button>
      </div>
      @if (store.items().length === 0) {
        <p class="empty muted">{{ store.loading() ? 'Loading...' : 'You are all caught up.' }}</p>
      }
      @for (n of store.items(); track n.id) {
        <button mat-menu-item type="button" class="item" [class.unread]="!n.read" (click)="store.open(n)" data-testid="notification-item">
          <span class="msg">
            @if (!n.read) {
              <span class="dot" aria-label="Unread"></span>
            }
            {{ n.message }}
          </span>
          <span class="when muted">{{ n.createdAt | relativeTime }}</span>
        </button>
      }
      <a mat-menu-item routerLink="/notifications" data-testid="notification-view-all">View all</a>
    </mat-menu>
  `,
  styles: `
    .bell { position: relative; }
    .badge {
      position: absolute;
      top: 2px;
      right: 0;
      display: flex;
      align-items: center;
      justify-content: center;
      min-width: 18px;
      height: 18px;
      padding: 0 4px;
      border-radius: 9px;
      background: #c62828;
      color: #fff;
      font: 700 10px/1 Roboto, sans-serif;
      box-shadow: 0 0 0 2px var(--mat-sys-primary);
      box-sizing: border-box;
      pointer-events: none;
    }
    .menu-head { display: flex; align-items: center; justify-content: space-between; padding: 4px 8px 4px 16px; min-width: 280px; }
    .empty { padding: 12px 16px; margin: 0; }
    .item { height: auto; min-height: 48px; padding-block: 8px; }
    .item ::ng-deep .mat-mdc-menu-item-text { display: flex; flex-direction: column; align-items: flex-start; max-width: 320px; white-space: normal; }
    .msg { font: var(--mat-sys-body-medium); }
    .unread .msg { font-weight: 600; }
    .when { font: var(--mat-sys-label-small); }
    .dot { display: inline-block; width: 8px; height: 8px; border-radius: 50%; background: var(--mat-sys-primary); margin-right: 6px; }
  `,
})
export class NotificationBell {
  protected readonly store = inject(NotificationStore);
}

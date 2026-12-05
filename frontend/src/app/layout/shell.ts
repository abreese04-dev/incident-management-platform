import { BreakpointObserver } from '@angular/cdk/layout';
import { ChangeDetectionStrategy, Component, computed, inject, linkedSignal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatListModule } from '@angular/material/list';
import { MatMenuModule } from '@angular/material/menu';
import { MatSidenavModule } from '@angular/material/sidenav';
import { MatToolbarModule } from '@angular/material/toolbar';
import { MatTooltipModule } from '@angular/material/tooltip';
import { RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { map } from 'rxjs';
import { AuthStore } from '../core/auth/auth.store';
import { ROLE_LABEL } from '../core/models';
import { RealtimeService } from '../core/realtime/realtime.service';
import { NotificationBell } from '../features/notifications/notification-bell';
import { NotificationStore } from '../features/notifications/notification.store';
import { UserAvatar } from '../shared/user-avatar';

interface NavItem {
  label: string;
  icon: string;
  link: string;
  testId: string;
}

const STATUS_TEXT = { connected: 'Live', connecting: 'Connecting', disconnected: 'Offline' } as const;

@Component({
  selector: 'app-shell',
  imports: [
    RouterOutlet,
    RouterLink,
    RouterLinkActive,
    MatToolbarModule,
    MatSidenavModule,
    MatListModule,
    MatIconModule,
    MatButtonModule,
    MatMenuModule,
    MatTooltipModule,
    NotificationBell,
    UserAvatar,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './shell.html',
  styleUrl: './shell.scss',
})
export class Shell {
  protected readonly auth = inject(AuthStore);
  protected readonly realtime = inject(RealtimeService);
  // Instantiated here so unread counts load and pushes are handled for the whole session.
  private readonly notifications = inject(NotificationStore);

  private readonly breakpoints = inject(BreakpointObserver);
  protected readonly isMobile = toSignal(
    this.breakpoints.observe('(max-width: 959.98px)').pipe(map((r) => r.matches)),
    { initialValue: false },
  );
  /** Open by default on desktop, closed by default on mobile; reset when the breakpoint flips. */
  protected readonly navOpen = linkedSignal(() => !this.isMobile());

  protected readonly roleLabel = computed(() => {
    const role = this.auth.role();
    return role ? ROLE_LABEL[role] : '';
  });

  protected readonly statusText = computed(() => STATUS_TEXT[this.realtime.status()]);

  protected readonly navItems = computed<NavItem[]>(() => {
    const items: NavItem[] = [];
    if (this.auth.isStaff()) {
      items.push({ label: 'Dashboard', icon: 'dashboard', link: '/dashboard', testId: 'nav-dashboard' });
    }
    items.push({ label: 'Incidents', icon: 'list_alt', link: '/incidents', testId: 'nav-incidents' });
    items.push({ label: 'Notifications', icon: 'notifications', link: '/notifications', testId: 'nav-notifications' });
    return items;
  });

  protected readonly adminItems = computed<NavItem[]>(() =>
    this.auth.isAdmin()
      ? [
          { label: 'Users', icon: 'group', link: '/admin/users', testId: 'nav-admin-users' },
          { label: 'SLA policies', icon: 'timer', link: '/admin/sla-policies', testId: 'nav-admin-sla' },
          { label: 'Audit log', icon: 'fact_check', link: '/admin/audit', testId: 'nav-admin-audit' },
        ]
      : [],
  );

  protected onNavigate(): void {
    if (this.isMobile()) this.navOpen.set(false);
  }

  protected logout(): void {
    this.auth.logout();
  }
}

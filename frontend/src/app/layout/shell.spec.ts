import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { signal } from '@angular/core';
import { AuthStore } from '../core/auth/auth.store';
import { Role, isStaffRole } from '../core/models';
import { RealtimeService } from '../core/realtime/realtime.service';
import { NotificationStore } from '../features/notifications/notification.store';
import { user } from '../../testing/fixtures';
import { Shell } from './shell';

function setup(role: Role, unread = 0) {
  const u = user(role);
  TestBed.configureTestingModule({
    providers: [
      provideRouter([]),
      {
        provide: AuthStore,
        useValue: {
          user: signal(u).asReadonly(),
          role: signal(role).asReadonly(),
          isStaff: () => isStaffRole(role),
          isAdmin: () => role === 'ADMIN',
          userId: () => u.id,
          logout: vi.fn(),
        },
      },
      { provide: RealtimeService, useValue: { status: signal('connected').asReadonly() } },
      {
        provide: NotificationStore,
        useValue: {
          unreadCount: signal(unread).asReadonly(),
          items: signal([]).asReadonly(),
          loading: signal(false).asReadonly(),
          loadRecent: vi.fn(),
          markAllRead: vi.fn(),
          open: vi.fn(),
        },
      },
    ],
  });
  const fixture = TestBed.createComponent(Shell);
  fixture.detectChanges();
  return fixture.nativeElement as HTMLElement;
}

const navIds = (el: HTMLElement) => [...el.querySelectorAll('[data-testid^="nav-"]')].map((n) => n.getAttribute('data-testid'));

describe('Shell', () => {
  it('requesters only see Incidents and Notifications', () => {
    expect(navIds(setup('REQUESTER'))).toEqual(['nav-incidents', 'nav-notifications']);
  });

  it('agents also get the dashboard but no admin section', () => {
    expect(navIds(setup('AGENT'))).toEqual(['nav-dashboard', 'nav-incidents', 'nav-notifications']);
  });

  it('admins also get users, SLA policies and audit log', () => {
    expect(navIds(setup('ADMIN'))).toEqual([
      'nav-dashboard',
      'nav-incidents',
      'nav-notifications',
      'nav-admin-users',
      'nav-admin-sla',
      'nav-admin-audit',
    ]);
  });

  it('shows the unread badge only when there are unread notifications, and the connection status', () => {
    const none = setup('AGENT', 0);
    expect(none.querySelector('[data-testid="notification-badge"]')).toBeNull();
    expect(none.querySelector('[data-testid="connection-status"]')?.getAttribute('data-status')).toBe('connected');
  });

  it('caps the badge text at 99+ and exposes the count to screen readers', () => {
    TestBed.resetTestingModule();
    const el = setup('AGENT', 120);
    expect(el.querySelector('[data-testid="notification-badge"]')?.textContent?.trim()).toBe('99+');
    expect(el.querySelector('[data-testid="notification-bell"]')?.getAttribute('aria-label')).toBe('Notifications, 120 unread');
  });
});

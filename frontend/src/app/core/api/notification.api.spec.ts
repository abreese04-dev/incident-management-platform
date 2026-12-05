import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { SKIP_ERROR_TOAST } from '../http/problem';
import { NotificationApi } from './notification.api';

describe('NotificationApi', () => {
  it('polls the unread count without the global error snackbar (a background request must fail quietly)', () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const http = TestBed.inject(HttpTestingController);
    TestBed.inject(NotificationApi).unreadCount().subscribe();
    const req = http.expectOne('/api/notifications/unread-count');
    expect(req.request.context.get(SKIP_ERROR_TOAST)).toBe(true);
    req.flush({ count: 0 });
  });
});

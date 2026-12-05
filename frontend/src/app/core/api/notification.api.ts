import { HttpClient, HttpContext, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { SKIP_ERROR_TOAST } from '../http/problem';
import { NotificationDto, Page } from '../models';

@Injectable({ providedIn: 'root' })
export class NotificationApi {
  private readonly http = inject(HttpClient);

  list(opts: { unreadOnly?: boolean; page?: number; size?: number } = {}): Observable<Page<NotificationDto>> {
    let params = new HttpParams();
    if (opts.unreadOnly != null) params = params.set('unreadOnly', opts.unreadOnly);
    if (opts.page != null) params = params.set('page', opts.page);
    if (opts.size != null) params = params.set('size', opts.size);
    return this.http.get<Page<NotificationDto>>('/api/notifications', { params });
  }

  /** Background poll: the store handles failures itself, so keep the global error snackbar quiet. */
  unreadCount(): Observable<{ count: number }> {
    return this.http.get<{ count: number }>('/api/notifications/unread-count', {
      context: new HttpContext().set(SKIP_ERROR_TOAST, true),
    });
  }

  markRead(id: number): Observable<void> {
    return this.http.post<void>(`/api/notifications/${id}/read`, null);
  }

  markAllRead(): Observable<void> {
    return this.http.post<void>('/api/notifications/read-all', null);
  }
}

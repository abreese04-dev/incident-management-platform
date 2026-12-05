import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { AnalyticsSummary, AuditEventDto, Page, Priority, SlaPolicyDto } from '../models';

export interface AuditQuery {
  entityType?: string;
  entityId?: number | null;
  actorId?: number | null;
  action?: string;
  from?: string;
  to?: string;
  page?: number;
  size?: number;
}

@Injectable({ providedIn: 'root' })
export class AnalyticsApi {
  private readonly http = inject(HttpClient);

  summary(days: number): Observable<AnalyticsSummary> {
    return this.http.get<AnalyticsSummary>('/api/analytics/summary', {
      params: new HttpParams().set('days', days),
    });
  }
}

@Injectable({ providedIn: 'root' })
export class SlaApi {
  private readonly http = inject(HttpClient);

  list(): Observable<SlaPolicyDto[]> {
    return this.http.get<SlaPolicyDto[]>('/api/sla-policies');
  }

  update(
    priority: Priority,
    body: { responseMinutes: number; resolutionMinutes: number },
  ): Observable<SlaPolicyDto> {
    return this.http.put<SlaPolicyDto>(`/api/sla-policies/${priority}`, body);
  }
}

@Injectable({ providedIn: 'root' })
export class AuditApi {
  private readonly http = inject(HttpClient);

  list(query: AuditQuery): Observable<Page<AuditEventDto>> {
    let params = new HttpParams();
    if (query.entityType) params = params.set('entityType', query.entityType);
    if (query.entityId != null) params = params.set('entityId', query.entityId);
    if (query.actorId != null) params = params.set('actorId', query.actorId);
    if (query.action) params = params.set('action', query.action);
    if (query.from) params = params.set('from', query.from);
    if (query.to) params = params.set('to', query.to);
    if (query.page != null) params = params.set('page', query.page);
    if (query.size != null) params = params.set('size', query.size);
    return this.http.get<Page<AuditEventDto>>('/api/audit', { params });
  }
}

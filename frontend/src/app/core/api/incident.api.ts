import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import {
  AuditEventDto,
  Category,
  CommentDto,
  IncidentDto,
  IncidentSummary,
  Page,
  Priority,
  Status,
} from '../models';

export interface IncidentQuery {
  q?: string;
  status?: Status[];
  priority?: Priority[];
  category?: Category | null;
  assigneeId?: number | null;
  reporterId?: number | null;
  unassigned?: boolean;
  breached?: boolean;
  page?: number;
  size?: number;
  /** `field,dir` */
  sort?: string;
}

export interface CreateIncidentRequest {
  title: string;
  description: string;
  priority: Priority;
  category: Category;
}

export interface UpdateIncidentRequest {
  version: number;
  title?: string;
  description?: string;
  priority?: Priority;
  category?: Category;
}

export function toIncidentHttpParams(query: IncidentQuery): HttpParams {
  let params = new HttpParams();
  if (query.q) params = params.set('q', query.q);
  for (const s of query.status ?? []) params = params.append('status', s);
  for (const p of query.priority ?? []) params = params.append('priority', p);
  if (query.category) params = params.set('category', query.category);
  if (query.assigneeId != null) params = params.set('assigneeId', query.assigneeId);
  if (query.reporterId != null) params = params.set('reporterId', query.reporterId);
  if (query.unassigned) params = params.set('unassigned', 'true');
  if (query.breached) params = params.set('breached', 'true');
  if (query.page != null) params = params.set('page', query.page);
  if (query.size != null) params = params.set('size', query.size);
  if (query.sort) params = params.set('sort', query.sort);
  return params;
}

@Injectable({ providedIn: 'root' })
export class IncidentApi {
  private readonly http = inject(HttpClient);
  private readonly base = '/api/incidents';

  list(query: IncidentQuery): Observable<Page<IncidentSummary>> {
    return this.http.get<Page<IncidentSummary>>(this.base, { params: toIncidentHttpParams(query) });
  }

  get(id: number): Observable<IncidentDto> {
    return this.http.get<IncidentDto>(`${this.base}/${id}`);
  }

  create(body: CreateIncidentRequest): Observable<IncidentDto> {
    return this.http.post<IncidentDto>(this.base, body);
  }

  update(id: number, body: UpdateIncidentRequest): Observable<IncidentDto> {
    return this.http.patch<IncidentDto>(`${this.base}/${id}`, body);
  }

  assign(id: number, version: number, assigneeId: number | null): Observable<IncidentDto> {
    return this.http.post<IncidentDto>(`${this.base}/${id}/assign`, { version, assigneeId });
  }

  transition(
    id: number,
    version: number,
    targetStatus: Status,
    resolutionNote?: string,
  ): Observable<IncidentDto> {
    const body: Record<string, unknown> = { version, targetStatus };
    if (resolutionNote) body['resolutionNote'] = resolutionNote;
    return this.http.post<IncidentDto>(`${this.base}/${id}/transition`, body);
  }

  escalate(id: number, version: number, reason: string): Observable<IncidentDto> {
    return this.http.post<IncidentDto>(`${this.base}/${id}/escalate`, { version, reason });
  }

  comments(id: number): Observable<CommentDto[]> {
    return this.http.get<CommentDto[]>(`${this.base}/${id}/comments`);
  }

  addComment(id: number, body: string, internal: boolean): Observable<CommentDto> {
    return this.http.post<CommentDto>(`${this.base}/${id}/comments`, { body, internal });
  }

  history(id: number): Observable<AuditEventDto[]> {
    return this.http.get<AuditEventDto[]>(`${this.base}/${id}/history`);
  }
}

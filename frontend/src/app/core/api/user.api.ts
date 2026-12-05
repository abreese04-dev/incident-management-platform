import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { Page, Role, UserDto } from '../models';

export interface UserQuery {
  role?: Role;
  q?: string;
  active?: boolean;
  page?: number;
  size?: number;
}

export interface CreateUserRequest {
  email: string;
  password: string;
  fullName: string;
  role: Role;
}

export interface UpdateUserRequest {
  fullName?: string;
  role?: Role;
  active?: boolean;
}

@Injectable({ providedIn: 'root' })
export class UserApi {
  private readonly http = inject(HttpClient);

  list(query: UserQuery = {}): Observable<Page<UserDto>> {
    let params = new HttpParams();
    if (query.role) params = params.set('role', query.role);
    if (query.q) params = params.set('q', query.q);
    if (query.active != null) params = params.set('active', query.active);
    if (query.page != null) params = params.set('page', query.page);
    if (query.size != null) params = params.set('size', query.size);
    return this.http.get<Page<UserDto>>('/api/users', { params });
  }

  create(body: CreateUserRequest): Observable<UserDto> {
    return this.http.post<UserDto>('/api/users', body);
  }

  update(id: number, body: UpdateUserRequest): Observable<UserDto> {
    return this.http.patch<UserDto>(`/api/users/${id}`, body);
  }
}

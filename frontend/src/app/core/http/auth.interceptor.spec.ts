import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { authResponse } from '../../../testing/fixtures';
import { AuthStore } from '../auth/auth.store';
import { authInterceptor } from './auth.interceptor';

const UNAUTHORIZED = { status: 401, statusText: 'Unauthorized' };

describe('authInterceptor', () => {
  let http: HttpClient;
  let httpMock: HttpTestingController;
  let store: AuthStore;
  let router: Router;

  beforeEach(async () => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withInterceptors([authInterceptor])),
        provideHttpClientTesting(),
        provideRouter([
          { path: 'login', children: [] },
          { path: 'incidents', children: [] },
        ]),
      ],
    });
    http = TestBed.inject(HttpClient);
    httpMock = TestBed.inject(HttpTestingController);
    store = TestBed.inject(AuthStore);
    router = TestBed.inject(Router);

    store.login('a@ims.dev', 'pw').subscribe();
    httpMock.expectOne('/api/auth/login').flush(authResponse('tok-1'));
    await router.navigateByUrl('/incidents');
  });

  afterEach(() => httpMock.verify());

  it('adds the Bearer header to API calls', () => {
    http.get('/api/incidents').subscribe();
    const req = httpMock.expectOne('/api/incidents');
    expect(req.request.headers.get('Authorization')).toBe('Bearer tok-1');
    req.flush({});
  });

  it('does not attach the token to auth endpoints', () => {
    http.post('/api/auth/login', {}).subscribe();
    const req = httpMock.expectOne('/api/auth/login');
    expect(req.request.headers.has('Authorization')).toBe(false);
    req.flush(authResponse('x'));
  });

  it('on 401 performs ONE refresh shared by concurrent requests, then retries each with the new token', () => {
    const results: unknown[] = [];
    http.get('/api/a').subscribe((r) => results.push(r));
    http.get('/api/b').subscribe((r) => results.push(r));

    const a = httpMock.expectOne('/api/a');
    const b = httpMock.expectOne('/api/b');
    a.flush(null, UNAUTHORIZED);
    b.flush(null, UNAUTHORIZED);

    // exactly one refresh for both failures
    const refresh = httpMock.expectOne('/api/auth/refresh');
    refresh.flush(authResponse('tok-2'));

    const retryA = httpMock.expectOne('/api/a');
    const retryB = httpMock.expectOne('/api/b');
    expect(retryA.request.headers.get('Authorization')).toBe('Bearer tok-2');
    expect(retryB.request.headers.get('Authorization')).toBe('Bearer tok-2');
    retryA.flush('A');
    retryB.flush('B');

    expect(results.sort()).toEqual(['A', 'B']);
    expect(store.token()).toBe('tok-2');
  });

  it('retries only once: a second 401 after a successful refresh is surfaced', () => {
    let status = 0;
    http.get('/api/a').subscribe({ error: (e) => (status = e.status) });

    httpMock.expectOne('/api/a').flush(null, UNAUTHORIZED);
    httpMock.expectOne('/api/auth/refresh').flush(authResponse('tok-2'));
    httpMock.expectOne('/api/a').flush(null, UNAUTHORIZED);

    expect(status).toBe(401);
    httpMock.expectNone('/api/auth/refresh');
  });

  it('logs out and redirects to /login?returnUrl= when the refresh fails', async () => {
    let status = 0;
    http.get('/api/a').subscribe({ error: (e) => (status = e.status) });

    httpMock.expectOne('/api/a').flush(null, UNAUTHORIZED);
    httpMock.expectOne('/api/auth/refresh').flush(null, UNAUTHORIZED);
    await new Promise((r) => setTimeout(r, 0));

    expect(status).toBe(401);
    expect(store.isAuthenticated()).toBe(false);
    expect(router.url).toBe('/login?returnUrl=%2Fincidents');
  });

  it('does not try to refresh when the login endpoint itself returns 401', () => {
    let status = 0;
    http.post('/api/auth/login', {}).subscribe({ error: (e) => (status = e.status) });
    httpMock.expectOne('/api/auth/login').flush(null, UNAUTHORIZED);

    expect(status).toBe(401);
    httpMock.expectNone('/api/auth/refresh');
  });

  it('does not refresh for non-401 errors', () => {
    let status = 0;
    http.get('/api/a').subscribe({ error: (e) => (status = e.status) });
    httpMock.expectOne('/api/a').flush(null, { status: 403, statusText: 'Forbidden' });

    expect(status).toBe(403);
    httpMock.expectNone('/api/auth/refresh');
  });
});

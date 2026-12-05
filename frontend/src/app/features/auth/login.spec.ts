import { HttpErrorResponse } from '@angular/common/http';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { of, throwError } from 'rxjs';
import { user } from '../../../testing/fixtures';
import { AuthStore } from '../../core/auth/auth.store';
import { DEMO_PASSWORD, Login, safeReturnUrl } from './login';

describe('Login', () => {
  let auth: { login: ReturnType<typeof vi.fn>; landingUrl: (r?: string) => string };
  let fixture: ComponentFixture<Login>;
  let router: Router;

  beforeEach(() => {
    auth = { login: vi.fn(), landingUrl: (r) => (r === 'REQUESTER' ? '/incidents' : '/dashboard') };
    TestBed.configureTestingModule({
      providers: [provideRouter([{ path: '**', children: [] }]), { provide: AuthStore, useValue: auth }],
    });
    router = TestBed.inject(Router);
    fixture = TestBed.createComponent(Login);
    fixture.detectChanges();
  });

  const el = () => fixture.nativeElement as HTMLElement;
  const input = (id: string) => el().querySelector(`[data-testid="${id}"]`) as HTMLInputElement;
  const click = (id: string) => {
    (el().querySelector(`[data-testid="${id}"]`) as HTMLElement).click();
    fixture.detectChanges();
  };

  it('demo buttons fill the form with the demo account and shared password', () => {
    click('demo-agent');
    expect(input('login-email').value).toBe('alex.agent@ims.dev');
    expect(input('login-password').value).toBe(DEMO_PASSWORD);

    click('demo-requester');
    expect(input('login-email').value).toBe('riley@ims.dev');
    click('demo-admin');
    expect(input('login-email').value).toBe('admin@ims.dev');
  });

  it('does not call the API for an empty form and shows validation messages', () => {
    click('login-submit');
    expect(auth.login).not.toHaveBeenCalled();
    expect(el().textContent).toContain('Email is required');
    expect(el().textContent).toContain('Password is required');
  });

  it('signs in and lands requesters on /incidents', () => {
    auth.login.mockReturnValue(of(user('REQUESTER')));
    const nav = vi.spyOn(router, 'navigateByUrl');
    click('demo-requester');
    click('login-submit');

    expect(auth.login).toHaveBeenCalledWith('riley@ims.dev', DEMO_PASSWORD);
    expect(nav).toHaveBeenCalledWith('/incidents');
  });

  it('shows an inline error on bad credentials and re-enables the form', () => {
    auth.login.mockReturnValue(throwError(() => new HttpErrorResponse({ status: 401 })));
    click('demo-agent');
    click('login-submit');

    expect(el().querySelector('[data-testid="login-error"]')?.textContent).toContain('Invalid email or password');
    expect(input('login-submit').disabled).toBe(false);
  });

  it('explains rate limiting (HTTP 429) instead of showing a generic error', () => {
    auth.login.mockReturnValue(throwError(() => new HttpErrorResponse({ status: 429 })));
    click('demo-agent');
    click('login-submit');

    const text = el().querySelector('[data-testid="login-error"]')?.textContent;
    expect(text).toContain('Too many attempts. Please wait a minute and try again.');
    expect(text).not.toContain('Could not sign in');
    expect(input('login-submit').disabled).toBe(false);
  });
});

describe('safeReturnUrl', () => {
  it('only allows in-app relative URLs', () => {
    expect(safeReturnUrl('/incidents/5?tab=1')).toBe('/incidents/5?tab=1');
    expect(safeReturnUrl('https://evil.example')).toBeNull();
    expect(safeReturnUrl('//evil.example')).toBeNull();
    expect(safeReturnUrl('/login')).toBeNull();
    expect(safeReturnUrl(null)).toBeNull();
  });
});

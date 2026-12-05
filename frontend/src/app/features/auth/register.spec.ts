import { HttpErrorResponse } from '@angular/common/http';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { throwError } from 'rxjs';
import { AuthStore } from '../../core/auth/auth.store';
import { Register } from './register';

describe('Register', () => {
  let auth: {
    register: ReturnType<typeof vi.fn>;
    login: ReturnType<typeof vi.fn>;
    landingUrl: (r?: string) => string;
  };
  let fixture: ComponentFixture<Register>;

  beforeEach(() => {
    auth = { register: vi.fn(), login: vi.fn(), landingUrl: () => '/incidents' };
    TestBed.configureTestingModule({
      providers: [provideRouter([{ path: '**', children: [] }]), { provide: AuthStore, useValue: auth }],
    });
    fixture = TestBed.createComponent(Register);
    fixture.detectChanges();
  });

  const el = () => fixture.nativeElement as HTMLElement;
  const type = (id: string, value: string) => {
    const input = el().querySelector(`[data-testid="${id}"]`) as HTMLInputElement;
    input.value = value;
    input.dispatchEvent(new Event('input'));
  };

  it('explains rate limiting (HTTP 429) instead of showing a generic error', () => {
    auth.register.mockReturnValue(throwError(() => new HttpErrorResponse({ status: 429 })));
    type('register-name', 'New Person');
    type('register-email', 'new.person@example.com');
    type('register-password', 'Passw0rd!');
    fixture.detectChanges();

    (el().querySelector('[data-testid="register-submit"]') as HTMLElement).click();
    fixture.detectChanges();

    expect(auth.register).toHaveBeenCalledWith('new.person@example.com', 'Passw0rd!', 'New Person');
    const text = el().querySelector('[data-testid="register-error"]')?.textContent;
    expect(text).toContain('Too many attempts. Please wait a minute and try again.');
    expect(text).not.toContain('Something went wrong');
  });
});

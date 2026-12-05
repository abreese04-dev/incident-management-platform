import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { ToastService } from '../../core/toast.service';
import { IncidentCreate } from './incident-create';

describe('IncidentCreate validation', () => {
  function setup() {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: ToastService, useValue: { success: vi.fn(), info: vi.fn(), error: vi.fn() } },
      ],
    });
    const fixture = TestBed.createComponent(IncidentCreate);
    fixture.detectChanges();
    const el = fixture.nativeElement as HTMLElement;
    const type = (testId: string, value: string) => {
      const input = el.querySelector<HTMLInputElement | HTMLTextAreaElement>(`[data-testid="${testId}"]`)!;
      input.value = value;
      input.dispatchEvent(new Event('input'));
    };
    const submit = () => {
      el.querySelector<HTMLButtonElement>('[data-testid="incident-submit"]')!.click();
      fixture.detectChanges();
    };
    const errors = () => [...el.querySelectorAll('mat-error')].map((e) => e.textContent?.trim());
    return { type, submit, errors, http: TestBed.inject(HttpTestingController) };
  }

  it('says "Title is required" (not "too short") for an empty title, and sends nothing', () => {
    const { submit, errors, http } = setup();
    submit();
    expect(errors()).toEqual(['Title is required', 'Description is required']);
    http.expectNone('/api/incidents');
  });

  it('says "Title is required" for a whitespace-only title', () => {
    const { type, submit, errors } = setup();
    type('incident-title', '    ');
    type('incident-description', 'Something is broken');
    submit();
    expect(errors()).toEqual(['Title is required']);
  });

  it('reports a short non-blank title as too short', () => {
    const { type, submit, errors } = setup();
    type('incident-title', 'ab');
    type('incident-description', 'Something is broken');
    submit();
    expect(errors()).toEqual(['Title must be at least 3 characters']);
  });
});

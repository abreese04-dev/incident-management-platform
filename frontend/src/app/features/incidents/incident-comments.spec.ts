import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { IncidentComments } from './incident-comments';

describe('IncidentComments composer', () => {
  function setup(staff: boolean) {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const fixture = TestBed.createComponent(IncidentComments);
    fixture.componentRef.setInput('incidentId', 5);
    fixture.componentRef.setInput('staff', staff);
    fixture.detectChanges();
    const http = TestBed.inject(HttpTestingController);
    http.expectOne('/api/incidents/5/comments').flush([]);
    fixture.detectChanges();
    const el = fixture.nativeElement as HTMLElement;
    const type = (text: string) => {
      const input = el.querySelector<HTMLTextAreaElement>('[data-testid="comment-input"]')!;
      input.value = text;
      input.dispatchEvent(new Event('input'));
      fixture.detectChanges();
    };
    const send = () => {
      el.querySelector<HTMLButtonElement>('[data-testid="comment-submit"]')!.click();
      fixture.detectChanges();
    };
    return { el, http, type, send, fixture };
  }

  it('posts the comment when the submit button is clicked (the form has no NgForm, so it must handle the native submit)', () => {
    const { http, type, send, el, fixture } = setup(false);
    type('  Thanks, that fixed it  ');
    send();

    const req = http.expectOne('/api/incidents/5/comments');
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({ body: 'Thanks, that fixed it', internal: false });
    req.flush({
      id: 1,
      incidentId: 5,
      author: { id: 3, fullName: 'Riley', email: 'riley@ims.dev' },
      body: 'Thanks, that fixed it',
      internal: false,
      createdAt: '2026-12-05T12:00:00Z',
    });
    fixture.detectChanges();
    expect(el.querySelectorAll('[data-testid="comment-item"]').length).toBe(1);
  });

  it('never marks a requester comment as internal', () => {
    const { http, type, send } = setup(false);
    type('hello');
    send();
    expect(http.expectOne('/api/incidents/5/comments').request.body.internal).toBe(false);
  });

  it('does not post an empty comment', () => {
    const { http, send } = setup(true);
    send();
    http.expectNone('/api/incidents/5/comments');
  });
});

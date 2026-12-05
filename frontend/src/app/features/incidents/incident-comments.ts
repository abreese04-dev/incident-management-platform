import { ChangeDetectionStrategy, Component, effect, inject, input, signal, untracked } from '@angular/core';
import { FormControl, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatSlideToggleModule } from '@angular/material/slide-toggle';
import { catchError, of } from 'rxjs';
import { IncidentApi } from '../../core/api/incident.api';
import { CommentDto } from '../../core/models';
import { RelativeTimePipe } from '../../shared/relative-time.pipe';
import { UserAvatar } from '../../shared/user-avatar';

export const COMMENT_MAX = 5000;

@Component({
  selector: 'app-incident-comments',
  imports: [ReactiveFormsModule, MatButtonModule, MatFormFieldModule, MatIconModule, MatInputModule, MatSlideToggleModule, RelativeTimePipe, UserAvatar],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (loading() && comments().length === 0) {
      <p class="muted" role="status">Loading comments...</p>
    } @else if (comments().length === 0) {
      <p class="muted" data-testid="no-comments">No comments yet.</p>
    }

    <ol class="thread" aria-label="Comments">
      @for (c of comments(); track c.id) {
        <li class="comment" [class.internal]="c.internal" data-testid="comment-item" [attr.data-internal]="c.internal">
          <app-user-avatar [name]="c.author.fullName" [size]="32" />
          <div class="body">
            <div class="meta">
              <strong>{{ c.author.fullName }}</strong>
              @if (c.internal) {
                <span class="internal-tag"><mat-icon aria-hidden="true">lock</mat-icon> Internal note</span>
              }
              <span class="muted">{{ c.createdAt | relativeTime }}</span>
            </div>
            <p class="text">{{ c.body }}</p>
          </div>
        </li>
      }
    </ol>

    <!-- Standalone FormControls only: there is no NgForm here, so (ngSubmit) never fires. Handle the native event. -->
    <form class="composer" (submit)="$event.preventDefault(); submit()">
      <mat-form-field appearance="outline" class="full-width" subscriptSizing="dynamic">
        <mat-label>{{ internal.value ? 'Add an internal note' : 'Add a comment' }}</mat-label>
        <textarea matInput rows="3" [formControl]="body" [maxlength]="max" data-testid="comment-input"></textarea>
        <mat-hint align="end">{{ body.value.length }} / {{ max }}</mat-hint>
      </mat-form-field>
      <div class="composer-actions">
        @if (staff()) {
          <mat-slide-toggle [formControl]="internal" data-testid="comment-internal">Internal note (hidden from requester)</mat-slide-toggle>
        }
        <span class="spacer"></span>
        <button mat-flat-button type="submit" [disabled]="posting() || body.invalid" data-testid="comment-submit">
          {{ internal.value ? 'Add note' : 'Comment' }}
        </button>
      </div>
    </form>
  `,
  styles: `
    .thread { list-style: none; margin: 0 0 16px; padding: 0; display: flex; flex-direction: column; gap: 12px; }
    .comment { display: flex; gap: 12px; padding: 12px; border: 1px solid var(--ims-border); border-radius: 10px; }
    .comment.internal { background: #fff8e1; border-style: dashed; border-color: #b58900; }
    .body { flex: 1; min-width: 0; }
    .meta { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; font: var(--mat-sys-body-small); }
    .internal-tag { display: inline-flex; align-items: center; gap: 2px; color: #6d5000; font-weight: 600; }
    .internal-tag mat-icon { width: 16px; height: 16px; font-size: 16px; }
    .text { margin: 4px 0 0; white-space: pre-wrap; overflow-wrap: anywhere; }
    .composer-actions { display: flex; flex-wrap: wrap; align-items: center; gap: 12px; margin-top: 8px; }
    .spacer { flex: 1; }
  `,
})
export class IncidentComments {
  private readonly api = inject(IncidentApi);

  readonly incidentId = input.required<number>();
  readonly staff = input(false);
  /** Bump to force a reload (e.g. after a realtime event). */
  readonly refresh = input(0);

  protected readonly max = COMMENT_MAX;
  protected readonly comments = signal<CommentDto[]>([]);
  protected readonly loading = signal(false);
  protected readonly posting = signal(false);
  protected readonly body = new FormControl('', {
    nonNullable: true,
    validators: [Validators.required, Validators.maxLength(COMMENT_MAX), (c) => (c.value.trim() ? null : { blank: true })],
  });
  protected readonly internal = new FormControl(false, { nonNullable: true });

  constructor() {
    effect(() => {
      const id = this.incidentId();
      this.refresh();
      untracked(() => this.load(id));
    });
  }

  private load(id: number): void {
    this.loading.set(true);
    this.api
      .comments(id)
      .pipe(catchError(() => of(null)))
      .subscribe((list) => {
        if (list) this.comments.set(list);
        this.loading.set(false);
      });
  }

  protected submit(): void {
    if (this.body.invalid || this.posting()) return;
    this.posting.set(true);
    const internal = this.staff() && this.internal.value;
    this.api.addComment(this.incidentId(), this.body.value.trim(), internal).subscribe({
      next: (c) => {
        this.comments.update((list) => (list.some((x) => x.id === c.id) ? list : [...list, c]));
        this.body.reset('');
        this.posting.set(false);
      },
      error: () => this.posting.set(false),
    });
  }
}

import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, effect, inject, input, signal, untracked } from '@angular/core';
import { MatIconModule } from '@angular/material/icon';
import { catchError, of } from 'rxjs';
import { IncidentApi } from '../../core/api/incident.api';
import { AuditEventDto } from '../../core/models';
import { auditActionIcon, auditActionLabel, summarizeDetails } from '../../shared/audit-format';
import { RelativeTimePipe } from '../../shared/relative-time.pipe';

/** Staff-only timeline of audit events for one incident (newest first, as the API returns them). */
@Component({
  selector: 'app-incident-history',
  imports: [DatePipe, MatIconModule, RelativeTimePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (loading() && events().length === 0) {
      <p class="muted" role="status">Loading history...</p>
    } @else if (events().length === 0) {
      <p class="muted">No history yet.</p>
    }
    <ol class="timeline" aria-label="Incident history" data-testid="history-timeline">
      @for (e of events(); track e.id) {
        <li class="event" data-testid="history-event">
          <span class="icon"><mat-icon aria-hidden="true">{{ icon(e.action) }}</mat-icon></span>
          <div class="content">
            <div class="head">
              <strong>{{ label(e.action) }}</strong>
              <span class="muted">by {{ e.actor ? e.actor.fullName : 'System' }}</span>
              <time class="muted" [attr.datetime]="e.createdAt" [title]="e.createdAt | date: 'medium'">{{ e.createdAt | relativeTime }}</time>
            </div>
            @for (line of details(e); track $index) {
              <div class="detail">{{ line }}</div>
            }
          </div>
        </li>
      }
    </ol>
  `,
  styles: `
    .timeline { list-style: none; margin: 0; padding: 0 0 0 8px; position: relative; }
    .event { position: relative; display: flex; gap: 12px; padding-bottom: 16px; }
    .event:not(:last-child)::before { content: ''; position: absolute; left: 15px; top: 32px; bottom: 0; width: 2px; background: var(--ims-border); }
    .icon { flex: none; width: 32px; height: 32px; border-radius: 50%; background: var(--mat-sys-primary-container); color: var(--mat-sys-on-primary-container); display: inline-flex; align-items: center; justify-content: center; }
    .icon mat-icon { width: 18px; height: 18px; font-size: 18px; }
    .head { display: flex; flex-wrap: wrap; gap: 4px 8px; align-items: baseline; }
    .detail { font: var(--mat-sys-body-small); color: var(--mat-sys-on-surface-variant); overflow-wrap: anywhere; }
  `,
})
export class IncidentHistory {
  private readonly api = inject(IncidentApi);

  readonly incidentId = input.required<number>();
  readonly refresh = input(0);

  protected readonly events = signal<AuditEventDto[]>([]);
  protected readonly loading = signal(false);
  protected readonly label = auditActionLabel;
  protected readonly icon = auditActionIcon;
  protected readonly details = (e: AuditEventDto) => summarizeDetails(e.details);

  constructor() {
    effect(() => {
      const id = this.incidentId();
      this.refresh();
      untracked(() => {
        this.loading.set(true);
        this.api
          .history(id)
          .pipe(catchError(() => of(null)))
          .subscribe((list) => {
            if (list) this.events.set(list);
            this.loading.set(false);
          });
      });
    });
  }
}

import { HttpErrorResponse } from '@angular/common/http';
import { DatePipe } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  computed,
  effect,
  inject,
  input,
  signal,
  untracked,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { MatButtonModule } from '@angular/material/button';
import { MatDialog } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressBarModule } from '@angular/material/progress-bar';
import { MatSelectModule } from '@angular/material/select';
import { MatTabsModule } from '@angular/material/tabs';
import { RouterLink } from '@angular/router';
import { Observable, filter, finalize, merge } from 'rxjs';
import { IncidentApi } from '../../core/api/incident.api';
import { AuthStore } from '../../core/auth/auth.store';
import { isStaleVersion } from '../../core/http/problem';
import {
  CATEGORIES,
  CATEGORY_LABEL,
  Category,
  IncidentDto,
  PRIORITIES,
  PRIORITY_LABEL,
  Priority,
} from '../../core/models';
import { RealtimeService } from '../../core/realtime/realtime.service';
import { ToastService } from '../../core/toast.service';
import { ConfirmDialog, ConfirmDialogData, ConfirmDialogResult } from '../../shared/confirm-dialog';
import { EmptyState } from '../../shared/empty-state';
import { PriorityBadge } from '../../shared/priority-badge';
import { RelativeTimePipe } from '../../shared/relative-time.pipe';
import { SlaChip } from '../../shared/sla-chip';
import { StatusBadge } from '../../shared/status-badge';
import { UserAvatar } from '../../shared/user-avatar';
import { AssigneePicker } from './assignee-picker';
import { IncidentComments } from './incident-comments';
import { IncidentHistory } from './incident-history';
import { TransitionAction, availableActions } from './status-machine';

@Component({
  selector: 'app-incident-detail',
  imports: [
    DatePipe,
    RouterLink,
    MatButtonModule,
    MatFormFieldModule,
    MatIconModule,
    MatProgressBarModule,
    MatSelectModule,
    MatTabsModule,
    AssigneePicker,
    EmptyState,
    IncidentComments,
    IncidentHistory,
    PriorityBadge,
    RelativeTimePipe,
    SlaChip,
    StatusBadge,
    UserAvatar,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './incident-detail.html',
  styleUrl: './incident-detail.scss',
})
export class IncidentDetail {
  /** Bound from the route (:id) by withComponentInputBinding. */
  readonly id = input.required<string>();

  private readonly api = inject(IncidentApi);
  private readonly auth = inject(AuthStore);
  private readonly realtime = inject(RealtimeService);
  private readonly toast = inject(ToastService);
  private readonly dialog = inject(MatDialog);
  private readonly destroyRef = inject(DestroyRef);

  protected readonly incident = signal<IncidentDto | null>(null);
  protected readonly loading = signal(true);
  protected readonly notFound = signal(false);
  protected readonly busy = signal(false);
  /** Briefly true after the incident changed underneath us (realtime). */
  protected readonly flash = signal(false);
  /** Bumped to make the comments/history tabs reload. */
  protected readonly refreshKey = signal(0);

  protected readonly priorities = PRIORITIES;
  protected readonly categories = CATEGORIES;
  protected readonly priorityLabel = PRIORITY_LABEL;
  protected readonly categoryLabel = CATEGORY_LABEL;

  protected readonly staff = this.auth.isStaff;
  protected readonly numericId = computed(() => Number(this.id()));

  protected readonly isReporter = computed(() => {
    const inc = this.incident();
    return !!inc && inc.reporter.id === this.auth.userId();
  });
  protected readonly isFinal = computed(() => {
    const s = this.incident()?.status;
    return s === 'RESOLVED' || s === 'CLOSED';
  });
  protected readonly canEdit = computed(() => this.staff() && this.incident()?.status !== 'CLOSED');
  protected readonly canEscalate = computed(() => this.staff() && !!this.incident() && !this.isFinal());
  protected readonly actions = computed<TransitionAction[]>(() => {
    const inc = this.incident();
    return inc ? availableActions(inc.status, { isStaff: this.staff(), isReporter: this.isReporter() }) : [];
  });

  private flashTimer: ReturnType<typeof setTimeout> | undefined;

  constructor() {
    this.destroyRef.onDestroy(() => clearTimeout(this.flashTimer));

    effect(() => {
      const id = this.numericId();
      untracked(() => {
        this.incident.set(null);
        this.notFound.set(false);
        this.loading.set(true);
        this.load(id, false);
      });
    });

    // Incident events (staff topic) and push notifications (requesters) both mean "something changed".
    merge(
      this.realtime.incidentEvents$.pipe(
        filter((e) => e.incidentId === this.numericId() && e.version > (this.incident()?.version ?? 0)),
      ),
      this.realtime.notifications$.pipe(filter((n) => n.incidentId === this.numericId())),
    )
      .pipe(takeUntilDestroyed())
      .subscribe(() => this.load(this.numericId(), true));
  }

  protected reload(): void {
    this.load(this.numericId(), false);
  }

  private load(id: number, highlight: boolean): void {
    this.api.get(id).subscribe({
      next: (next) => {
        const prev = untracked(() => this.incident());
        if (id !== untracked(() => this.numericId())) return;
        this.incident.set(next);
        this.loading.set(false);
        if (prev && prev.version !== next.version) {
          this.refreshKey.update((k) => k + 1);
          if (highlight) this.highlight();
        }
      },
      error: (err: unknown) => {
        this.loading.set(false);
        if (err instanceof HttpErrorResponse && err.status === 404) this.notFound.set(true);
      },
    });
  }

  private highlight(): void {
    this.flash.set(true);
    clearTimeout(this.flashTimer);
    this.flashTimer = setTimeout(() => this.flash.set(false), 2500);
  }

  /** Runs a version-guarded mutation; on 409 STALE_VERSION tells the user and reloads. */
  private run(op: (incident: IncidentDto) => Observable<IncidentDto>, successMessage?: string): void {
    const current = this.incident();
    if (!current || this.busy()) return;
    this.busy.set(true);
    op(current)
      .pipe(finalize(() => this.busy.set(false)))
      .subscribe({
        next: (updated) => {
          this.incident.set(updated);
          this.refreshKey.update((k) => k + 1);
          if (successMessage) this.toast.success(successMessage);
        },
        error: (err: unknown) => {
          if (isStaleVersion(err)) {
            this.toast.info('Updated by someone else, reloaded');
            this.load(current.id, false);
          }
          // Other errors (422, 409 INVALID_TRANSITION, ...) are shown by the global interceptor.
        },
      });
  }

  protected assign(assigneeId: number | null): void {
    this.run((i) => this.api.assign(i.id, i.version, assigneeId), assigneeId === null ? 'Unassigned' : 'Assignee updated');
  }

  protected setPriority(priority: Priority): void {
    if (priority === this.incident()?.priority) return;
    this.run((i) => this.api.update(i.id, { version: i.version, priority }), 'Priority updated');
  }

  protected setCategory(category: Category): void {
    if (category === this.incident()?.category) return;
    this.run((i) => this.api.update(i.id, { version: i.version, category }), 'Category updated');
  }

  protected transition(action: TransitionAction): void {
    const incident = this.incident();
    if (!incident) return;
    const go = (note?: string) =>
      this.run((i) => this.api.transition(i.id, i.version, action.target, note), `${incident.key}: ${action.label}`);

    if (action.requiresNote) {
      this.ask({
        title: `Resolve ${incident.key}`,
        message: 'Describe how the incident was resolved. The requester will see this note.',
        confirmLabel: 'Resolve',
        input: { label: 'Resolution note', required: true, maxLength: 5000 },
      }).subscribe((r) => r && go(r.text));
    } else if (action.confirm) {
      this.ask({
        title: `${action.label}?`,
        message: `This will close ${incident.key} without resolving it.`,
        confirmLabel: action.label,
        danger: true,
      }).subscribe((r) => r && go());
    } else {
      go();
    }
  }

  protected escalate(): void {
    const incident = this.incident();
    if (!incident) return;
    this.ask({
      title: `Escalate ${incident.key}`,
      message: 'Escalating raises the priority one level and notifies the assignee and all admins.',
      confirmLabel: 'Escalate',
      input: { label: 'Reason', required: true, maxLength: 500 },
    }).subscribe((r) => r && this.run((i) => this.api.escalate(i.id, i.version, r.text), `${incident.key} escalated`));
  }

  private ask(data: ConfirmDialogData): Observable<ConfirmDialogResult | undefined> {
    return this.dialog.open<ConfirmDialog, ConfirmDialogData, ConfirmDialogResult>(ConfirmDialog, { data, autoFocus: 'first-tabbable' }).afterClosed();
  }
}

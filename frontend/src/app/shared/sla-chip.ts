import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { MatIconModule } from '@angular/material/icon';
import { SLA_STATE_LABEL, SlaState } from '../core/models';
import { ClockService } from './clock.service';
import { countdownTo } from './format';

const ICON: Record<SlaState, string> = {
  ON_TRACK: 'schedule',
  AT_RISK: 'warning',
  BREACHED: 'error',
  MET: 'check_circle',
};

/** SLA state plus a relative countdown to resolutionDueAt. Icon + text, never colour alone. */
@Component({
  selector: 'app-sla-chip',
  imports: [MatIconModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <span class="chip" [attr.data-sla]="state()" data-testid="sla-chip">
      <mat-icon aria-hidden="true">{{ icon() }}</mat-icon>
      <span class="state">{{ label() }}</span>
      @if (countdown(); as c) {
        <span class="count">{{ c }}</span>
      }
    </span>
  `,
  styles: `
    .chip {
      display: inline-flex;
      align-items: center;
      gap: 4px;
      padding: 2px 10px 2px 6px;
      border-radius: 999px;
      font: var(--mat-sys-label-medium);
      white-space: nowrap;
      border: 1px solid currentColor;
    }
    mat-icon { width: 16px; height: 16px; font-size: 16px; }
    .state { font-weight: 600; }
    .count { opacity: 0.9; }
    .count::before { content: '\\00b7'; margin-right: 4px; }
    [data-sla='ON_TRACK'] { background: #e8f5e9; color: #1b5e20; }
    [data-sla='AT_RISK'] { background: #fff8e1; color: #6d5000; }
    [data-sla='BREACHED'] { background: #ffebee; color: #b71c1c; }
    [data-sla='MET'] { background: #e3f2fd; color: #0d47a1; }
  `,
})
export class SlaChip {
  private readonly clock = inject(ClockService);

  readonly state = input.required<SlaState>();
  readonly dueAt = input<string | null>(null);
  /** The incident is RESOLVED or CLOSED, so a countdown no longer makes sense. */
  readonly final = input(false);

  private readonly cd = computed(() => countdownTo(this.dueAt(), this.clock.now()));

  /**
   * BREACHED while the resolution deadline is still ahead can only mean the response SLA was missed,
   * so say that instead of the contradictory "Breached · 5h left".
   */
  readonly label = computed(() => {
    const c = this.cd();
    if (this.state() === 'BREACHED' && !this.final() && c && !c.overdue) return 'Response missed';
    return SLA_STATE_LABEL[this.state()] ?? this.state();
  });
  readonly icon = computed(() => ICON[this.state()] ?? 'schedule');
  readonly countdown = computed(() => {
    if (this.final() || this.state() === 'MET') return null;
    const text = this.cd()?.text;
    // Keep the chip short: "12h 48m over" instead of "overdue by 12h 48m".
    return text?.replace(/^overdue by (.*)$/, '$1 over') ?? null;
  });
}

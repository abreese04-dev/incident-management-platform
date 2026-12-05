import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { PRIORITY_LABEL, Priority } from '../core/models';

@Component({
  selector: 'app-priority-badge',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<span class="badge" [attr.data-priority]="priority()" data-testid="priority-badge">{{ label() }}</span>`,
  styles: `
    .badge {
      display: inline-flex;
      align-items: center;
      padding: 2px 10px;
      border-radius: 6px;
      font: var(--mat-sys-label-medium);
      font-weight: 600;
      white-space: nowrap;
      border: 1px solid currentColor;
    }
    [data-priority='P1'] { background: #ffebee; color: #b71c1c; }
    [data-priority='P2'] { background: #fbe9e7; color: #a33000; }
    [data-priority='P3'] { background: #fff8e1; color: #6d5000; }
    [data-priority='P4'] { background: #e0f2f1; color: #00695c; }
  `,
})
export class PriorityBadge {
  readonly priority = input.required<Priority>();
  /** Show "P1 Critical" (default) or just "P1". */
  readonly compact = input(false);
  readonly label = computed(() =>
    this.compact() ? this.priority() : `${this.priority()} ${PRIORITY_LABEL[this.priority()] ?? ''}`.trim(),
  );
}

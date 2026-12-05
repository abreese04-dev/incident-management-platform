import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { STATUS_LABEL, Status } from '../core/models';

@Component({
  selector: 'app-status-badge',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<span class="badge" [attr.data-status]="status()" data-testid="status-badge">{{ label() }}</span>`,
  styles: `
    .badge {
      display: inline-flex;
      align-items: center;
      padding: 2px 10px;
      border-radius: 999px;
      font: var(--mat-sys-label-medium);
      font-weight: 600;
      white-space: nowrap;
      border: 1px solid currentColor;
    }
    [data-status='OPEN'] { background: #e3f2fd; color: #0d47a1; }
    [data-status='IN_PROGRESS'] { background: #ede7f6; color: #4527a0; }
    [data-status='ON_HOLD'] { background: #fff3e0; color: #8a4300; }
    [data-status='RESOLVED'] { background: #e8f5e9; color: #1b5e20; }
    [data-status='CLOSED'] { background: #eceff1; color: #37474f; }
  `,
})
export class StatusBadge {
  readonly status = input.required<Status>();
  readonly label = computed(() => STATUS_LABEL[this.status()] ?? this.status());
}

import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { MatIconModule } from '@angular/material/icon';

export type StatTone = 'neutral' | 'good' | 'warn' | 'bad';

@Component({
  selector: 'app-stat-card',
  imports: [MatIconModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section class="card" [attr.data-tone]="tone()" [attr.aria-label]="label()">
      <div class="top">
        <span class="label">{{ label() }}</span>
        @if (icon()) {
          <mat-icon aria-hidden="true">{{ icon() }}</mat-icon>
        }
      </div>
      <div class="value" data-testid="stat-value">{{ value() }}</div>
      @if (hint()) {
        <div class="hint muted">{{ hint() }}</div>
      }
    </section>
  `,
  styles: `
    .card {
      background: var(--mat-sys-surface);
      border: 1px solid var(--ims-border);
      border-left: 4px solid var(--mat-sys-primary);
      border-radius: var(--ims-radius);
      padding: 14px 16px;
      min-height: 96px;
    }
    .card[data-tone='good'] { border-left-color: #2e7d32; }
    .card[data-tone='warn'] { border-left-color: #ef6c00; }
    .card[data-tone='bad'] { border-left-color: #c62828; }
    .top { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
    .label { font: var(--mat-sys-label-large); color: var(--mat-sys-on-surface-variant); }
    mat-icon { color: var(--mat-sys-on-surface-variant); }
    .value { font: var(--mat-sys-headline-medium); margin-top: 4px; }
    .hint { font: var(--mat-sys-body-small); margin-top: 2px; }
  `,
})
export class StatCard {
  readonly label = input.required<string>();
  readonly value = input.required<string | number>();
  readonly hint = input('');
  readonly icon = input('');
  readonly tone = input<StatTone>('neutral');
}

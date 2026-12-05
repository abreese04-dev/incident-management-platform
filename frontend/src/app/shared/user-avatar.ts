import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { initials } from './format';

const PALETTE = ['#1565c0', '#2e7d32', '#6a1b9a', '#c62828', '#00695c', '#ef6c00', '#4527a0', '#37474f'];

@Component({
  selector: 'app-user-avatar',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<span
    class="avatar"
    [style.width.px]="size()"
    [style.height.px]="size()"
    [style.font-size.px]="size() * 0.4"
    [style.background]="color()"
    [attr.title]="name()"
    aria-hidden="true"
    >{{ text() }}</span
  >`,
  styles: `
    .avatar {
      display: inline-flex;
      align-items: center;
      justify-content: center;
      border-radius: 50%;
      color: #fff;
      font-weight: 600;
      flex: none;
      user-select: none;
    }
  `,
})
export class UserAvatar {
  readonly name = input<string | null | undefined>('');
  readonly size = input(32);
  readonly text = computed(() => initials(this.name()));
  readonly color = computed(() => {
    const n = this.name() ?? '';
    let hash = 0;
    for (let i = 0; i < n.length; i++) hash = (hash * 31 + n.charCodeAt(i)) >>> 0;
    return PALETTE[hash % PALETTE.length];
  });
}

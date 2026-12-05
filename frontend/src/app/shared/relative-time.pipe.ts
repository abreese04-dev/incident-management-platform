import { Pipe, PipeTransform, inject } from '@angular/core';
import { ClockService } from './clock.service';
import { formatRelative } from './format';

/** `{{ iso | relativeTime }}`. Impure on purpose: it re-evaluates when the shared clock ticks. */
@Pipe({ name: 'relativeTime', pure: false })
export class RelativeTimePipe implements PipeTransform {
  private readonly clock = inject(ClockService);

  transform(value: string | null | undefined): string {
    return formatRelative(value, this.clock.now());
  }
}

/** Pure formatting helpers (unit tested). */

const MIN = 60_000;

export interface DurationOptions {
  /** Break long durations into days (1d 4h) instead of hours (28h). */
  days?: boolean;
}

/**
 * Formats a number of minutes as "2h 5m" (or "1d 4h" with `days`).
 * null/undefined/NaN render as "n/a".
 */
export function formatDuration(minutes: number | null | undefined, opts: DurationOptions = {}): string {
  if (minutes === null || minutes === undefined || Number.isNaN(minutes)) return 'n/a';
  const total = Math.max(0, Math.round(minutes));
  if (total === 0) return '0m';
  if (opts.days && total >= 1440) {
    const d = Math.floor(total / 1440);
    const h = Math.floor((total % 1440) / 60);
    return h ? `${d}d ${h}h` : `${d}d`;
  }
  const h = Math.floor(total / 60);
  const m = total % 60;
  if (h === 0) return `${m}m`;
  return m ? `${h}h ${m}m` : `${h}h`;
}

export function formatPercent(value: number | null | undefined): string {
  if (value === null || value === undefined || Number.isNaN(value)) return 'n/a';
  return `${Math.round(value * 10) / 10}%`;
}

export interface Countdown {
  /** e.g. "2h 15m left" or "overdue by 1h 5m" */
  text: string;
  overdue: boolean;
  /** Remaining (negative when overdue) in whole minutes. */
  minutes: number;
}

/** Relative countdown to a due date. `now` is injectable for tests. */
export function countdownTo(dueAt: string | null | undefined, now: number = Date.now()): Countdown | null {
  if (!dueAt) return null;
  const due = Date.parse(dueAt);
  if (Number.isNaN(due)) return null;
  const diffMin = Math.trunc((due - now) / MIN);
  if (diffMin >= 0) {
    return { text: `${formatDuration(diffMin, { days: true })} left`, overdue: false, minutes: diffMin };
  }
  return { text: `overdue by ${formatDuration(-diffMin, { days: true })}`, overdue: true, minutes: diffMin };
}

/** "just now", "5m ago", "3h ago", "2d ago", then a short date. Future values read "in 5m". */
export function formatRelative(iso: string | null | undefined, now: number = Date.now()): string {
  if (!iso) return '';
  const t = Date.parse(iso);
  if (Number.isNaN(t)) return '';
  const diff = now - t;
  const abs = Math.abs(diff);
  const future = diff < 0;
  const wrap = (s: string) => (future ? `in ${s}` : `${s} ago`);
  if (abs < MIN) return future ? 'in a moment' : 'just now';
  const mins = Math.floor(abs / MIN);
  if (mins < 60) return wrap(`${mins}m`);
  const hours = Math.floor(mins / 60);
  if (hours < 24) return wrap(`${hours}h`);
  const days = Math.floor(hours / 24);
  if (days < 30) return wrap(`${days}d`);
  return new Date(t).toLocaleDateString(undefined, { year: 'numeric', month: 'short', day: 'numeric' });
}

export function initials(name: string | null | undefined): string {
  const parts = (name ?? '').trim().split(/\s+/).filter(Boolean);
  if (parts.length === 0) return '?';
  if (parts.length === 1) return parts[0].slice(0, 2).toUpperCase();
  return (parts[0][0] + parts[parts.length - 1][0]).toUpperCase();
}

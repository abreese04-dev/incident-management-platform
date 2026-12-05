import { auditActionLabel, summarizeDetails } from './audit-format';
import { countdownTo, formatDuration, formatPercent, formatRelative, initials } from './format';

const NOW = Date.parse('2026-12-05T12:00:00Z');
const at = (offsetMinutes: number) => new Date(NOW + offsetMinutes * 60_000).toISOString();

describe('formatDuration', () => {
  it('renders null/undefined/NaN as n/a', () => {
    expect(formatDuration(null)).toBe('n/a');
    expect(formatDuration(undefined)).toBe('n/a');
    expect(formatDuration(Number.NaN)).toBe('n/a');
  });

  it('formats minutes, hours and mixed values', () => {
    expect(formatDuration(0)).toBe('0m');
    expect(formatDuration(45)).toBe('45m');
    expect(formatDuration(60)).toBe('1h');
    expect(formatDuration(135)).toBe('2h 15m');
    expect(formatDuration(135.4)).toBe('2h 15m');
  });

  it('keeps hours for long durations unless days are requested', () => {
    expect(formatDuration(1500)).toBe('25h');
    expect(formatDuration(1500, { days: true })).toBe('1d 1h');
    expect(formatDuration(2880, { days: true })).toBe('2d');
  });
});

describe('formatPercent', () => {
  it('handles null and rounds to one decimal', () => {
    expect(formatPercent(null)).toBe('n/a');
    expect(formatPercent(92.456)).toBe('92.5%');
    expect(formatPercent(100)).toBe('100%');
  });
});

describe('countdownTo', () => {
  it('counts down to a future due date', () => {
    expect(countdownTo(at(135), NOW)).toEqual({ text: '2h 15m left', overdue: false, minutes: 135 });
    expect(countdownTo(at(30), NOW)?.text).toBe('30m left');
  });

  it('uses days for long windows', () => {
    expect(countdownTo(at(3000), NOW)?.text).toBe('2d 2h left');
  });

  it('reports how long ago it was due when overdue', () => {
    const c = countdownTo(at(-65), NOW);
    expect(c).toEqual({ text: 'overdue by 1h 5m', overdue: true, minutes: -65 });
  });

  it('treats exactly-now as 0m left, not overdue', () => {
    expect(countdownTo(at(0), NOW)).toEqual({ text: '0m left', overdue: false, minutes: 0 });
  });

  it('returns null for missing or invalid dates', () => {
    expect(countdownTo(null, NOW)).toBeNull();
    expect(countdownTo('not a date', NOW)).toBeNull();
  });
});

describe('formatRelative', () => {
  it('formats past times', () => {
    expect(formatRelative(at(0), NOW)).toBe('just now');
    expect(formatRelative(at(-5), NOW)).toBe('5m ago');
    expect(formatRelative(at(-180), NOW)).toBe('3h ago');
    expect(formatRelative(at(-60 * 24 * 2), NOW)).toBe('2d ago');
  });

  it('formats future times', () => {
    expect(formatRelative(at(10), NOW)).toBe('in 10m');
  });

  it('is empty for missing input', () => {
    expect(formatRelative(null, NOW)).toBe('');
    expect(formatRelative('garbage', NOW)).toBe('');
  });
});

describe('initials', () => {
  it('takes first and last initials', () => {
    expect(initials('Alex Agent')).toBe('AA');
    expect(initials('Mary Jane Watson')).toBe('MW');
    expect(initials('madonna')).toBe('MA');
    expect(initials('')).toBe('?');
    expect(initials(null)).toBe('?');
  });
});

describe('audit formatting', () => {
  it('summarizes from/to details', () => {
    expect(summarizeDetails({ from: 'OPEN', to: 'IN_PROGRESS' })).toEqual(['OPEN → IN_PROGRESS']);
  });

  it('summarizes change maps', () => {
    expect(summarizeDetails({ changes: { priority: ['P3', 'P2'] } })).toEqual(['priority: P3 → P2']);
  });

  it('falls back to key: value and tolerates empty details', () => {
    expect(summarizeDetails({ reason: 'db down' })).toEqual(['reason: db down']);
    expect(summarizeDetails(null)).toEqual([]);
    expect(summarizeDetails({})).toEqual([]);
  });

  it('humanizes unknown actions', () => {
    expect(auditActionLabel('INCIDENT_STATUS_CHANGED')).toBe('Status changed');
    expect(auditActionLabel('SOMETHING_NEW')).toBe('something new');
  });
});

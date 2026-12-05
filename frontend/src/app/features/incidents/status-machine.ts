import { Status } from '../../core/models';

/** Who is asking? Both flags can be true (a staff member who reported the incident). */
export interface TransitionActor {
  isStaff: boolean;
  isReporter: boolean;
}

export interface TransitionAction {
  target: Status;
  label: string;
  icon: string;
  /** RESOLVED requires a resolution note. */
  requiresNote: boolean;
  /** Ask the user to confirm (cancel). */
  confirm: boolean;
  /** primary = main forward step (filled); secondary = stroked; danger = stroked, warn colour. */
  variant: 'primary' | 'secondary' | 'danger';
}

/**
 * The full status machine from docs/api-contract.md:
 *   OPEN -> IN_PROGRESS | CLOSED (cancel)
 *   IN_PROGRESS -> ON_HOLD | RESOLVED
 *   ON_HOLD -> IN_PROGRESS
 *   RESOLVED -> CLOSED | IN_PROGRESS (reopen)
 *   CLOSED -> (terminal)
 */
export const TRANSITIONS: Readonly<Record<Status, readonly Status[]>> = {
  OPEN: ['IN_PROGRESS', 'CLOSED'],
  IN_PROGRESS: ['ON_HOLD', 'RESOLVED'],
  ON_HOLD: ['IN_PROGRESS'],
  RESOLVED: ['CLOSED', 'IN_PROGRESS'],
  CLOSED: [],
};

/**
 * Staff may perform every transition. The reporter of the incident (any role)
 * may only confirm (RESOLVED -> CLOSED) or reopen (RESOLVED -> IN_PROGRESS) a
 * resolved incident. Everyone else gets nothing.
 */
export function allowedTargets(current: Status, actor: TransitionActor): Status[] {
  const all = TRANSITIONS[current];
  if (actor.isStaff) return [...all];
  if (actor.isReporter && current === 'RESOLVED') return [...all];
  return [];
}

export function canTransition(from: Status, to: Status, actor: TransitionActor): boolean {
  return allowedTargets(from, actor).includes(to);
}

const LABELS: Record<string, { label: string; icon: string }> = {
  'OPEN>IN_PROGRESS': { label: 'Start work', icon: 'play_arrow' },
  'OPEN>CLOSED': { label: 'Cancel incident', icon: 'cancel' },
  'IN_PROGRESS>ON_HOLD': { label: 'Put on hold', icon: 'pause' },
  'IN_PROGRESS>RESOLVED': { label: 'Resolve', icon: 'check_circle' },
  'ON_HOLD>IN_PROGRESS': { label: 'Resume work', icon: 'play_arrow' },
  'RESOLVED>CLOSED': { label: 'Close', icon: 'lock' },
  'RESOLVED>IN_PROGRESS': { label: 'Reopen', icon: 'replay' },
};

const VARIANT: Record<string, TransitionAction['variant']> = {
  'OPEN>IN_PROGRESS': 'primary',
  'OPEN>CLOSED': 'danger',
  'IN_PROGRESS>RESOLVED': 'primary',
  'ON_HOLD>IN_PROGRESS': 'primary',
  'RESOLVED>CLOSED': 'primary',
};

/** Buttons to render for the current status and actor. */
export function availableActions(current: Status, actor: TransitionActor): TransitionAction[] {
  return allowedTargets(current, actor).map((target) => {
    const meta = LABELS[`${current}>${target}`] ?? { label: target, icon: 'arrow_forward' };
    // A non-staff reporter closing their own resolved incident is "confirming" the fix.
    const label = !actor.isStaff && current === 'RESOLVED' && target === 'CLOSED' ? 'Confirm resolved' : meta.label;
    return {
      target,
      label,
      icon: meta.icon,
      requiresNote: target === 'RESOLVED',
      confirm: current === 'OPEN' && target === 'CLOSED',
      variant: VARIANT[`${current}>${target}`] ?? 'secondary',
    };
  });
}

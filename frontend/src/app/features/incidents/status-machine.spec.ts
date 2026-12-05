import { STATUSES, Status } from '../../core/models';
import { TRANSITIONS, TransitionActor, allowedTargets, availableActions, canTransition } from './status-machine';

const STAFF: TransitionActor = { isStaff: true, isReporter: false };
const STAFF_REPORTER: TransitionActor = { isStaff: true, isReporter: true };
const REPORTER: TransitionActor = { isStaff: false, isReporter: true };
const OTHER: TransitionActor = { isStaff: false, isReporter: false };

describe('status machine', () => {
  describe('staff (full matrix)', () => {
    const expected: Record<Status, Status[]> = {
      OPEN: ['IN_PROGRESS', 'CLOSED'],
      IN_PROGRESS: ['ON_HOLD', 'RESOLVED'],
      ON_HOLD: ['IN_PROGRESS'],
      RESOLVED: ['CLOSED', 'IN_PROGRESS'],
      CLOSED: [],
    };

    for (const from of STATUSES) {
      it(`${from} -> [${expected[from].join(', ') || 'terminal'}]`, () => {
        expect(allowedTargets(from, STAFF)).toEqual(expected[from]);
        for (const to of STATUSES) {
          expect(canTransition(from, to, STAFF)).toBe(expected[from].includes(to));
        }
      });
    }

    it('matches the transition table exactly', () => {
      for (const s of STATUSES) expect(allowedTargets(s, STAFF)).toEqual([...TRANSITIONS[s]]);
    });

    it('a staff member who is also the reporter gets the staff set', () => {
      for (const s of STATUSES) expect(allowedTargets(s, STAFF_REPORTER)).toEqual(allowedTargets(s, STAFF));
    });
  });

  describe('reporter (non-staff) rules', () => {
    it('may only confirm (CLOSED) or reopen (IN_PROGRESS) a RESOLVED incident', () => {
      expect(allowedTargets('RESOLVED', REPORTER).sort()).toEqual(['CLOSED', 'IN_PROGRESS']);
    });

    for (const s of STATUSES.filter((x) => x !== 'RESOLVED')) {
      it(`has no transitions from ${s}`, () => {
        expect(allowedTargets(s, REPORTER)).toEqual([]);
      });
    }

    it('cannot cancel their own OPEN incident (staff only)', () => {
      expect(canTransition('OPEN', 'CLOSED', REPORTER)).toBe(false);
    });
  });

  describe('someone who is neither staff nor the reporter', () => {
    for (const s of STATUSES) {
      it(`has no transitions from ${s}`, () => {
        expect(allowedTargets(s, OTHER)).toEqual([]);
        expect(availableActions(s, OTHER)).toEqual([]);
      });
    }
  });

  describe('availableActions', () => {
    it('flags RESOLVED as requiring a resolution note and nothing else', () => {
      const actions = availableActions('IN_PROGRESS', STAFF);
      expect(actions.find((a) => a.target === 'RESOLVED')?.requiresNote).toBe(true);
      expect(actions.find((a) => a.target === 'ON_HOLD')?.requiresNote).toBe(false);
    });

    it('asks to confirm cancelling an OPEN incident', () => {
      const cancel = availableActions('OPEN', STAFF).find((a) => a.target === 'CLOSED');
      expect(cancel?.label).toBe('Cancel incident');
      expect(cancel?.confirm).toBe(true);
    });

    it('labels the reporter close action as a confirmation', () => {
      const labels = availableActions('RESOLVED', REPORTER).map((a) => a.label);
      expect(labels).toEqual(['Confirm resolved', 'Reopen']);
    });

    it('gives staff "Close" and "Reopen" on a resolved incident', () => {
      expect(availableActions('RESOLVED', STAFF).map((a) => a.label)).toEqual(['Close', 'Reopen']);
    });

    it('fills only the main forward step; cancel is a danger action, reopen is secondary', () => {
      const v = (s: Parameters<typeof availableActions>[0], a: Parameters<typeof availableActions>[1]) =>
        Object.fromEntries(availableActions(s, a).map((x) => [x.target, x.variant]));
      expect(v('OPEN', STAFF)).toEqual({ IN_PROGRESS: 'primary', CLOSED: 'danger' });
      expect(v('IN_PROGRESS', STAFF)).toEqual({ ON_HOLD: 'secondary', RESOLVED: 'primary' });
      expect(v('RESOLVED', STAFF)).toEqual({ CLOSED: 'primary', IN_PROGRESS: 'secondary' });
    });

    it('offers nothing on a closed incident', () => {
      expect(availableActions('CLOSED', STAFF)).toEqual([]);
    });
  });
});

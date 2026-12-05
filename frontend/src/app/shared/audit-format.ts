import { AuditEventDto } from '../core/models';

export const AUDIT_ACTIONS = [
  'USER_REGISTERED',
  'USER_CREATED',
  'USER_UPDATED',
  'INCIDENT_CREATED',
  'INCIDENT_UPDATED',
  'INCIDENT_ASSIGNED',
  'INCIDENT_STATUS_CHANGED',
  'INCIDENT_ESCALATED',
  'INCIDENT_SLA_BREACHED',
  'COMMENT_ADDED',
  'SLA_POLICY_UPDATED',
] as const;

export const AUDIT_ENTITY_TYPES = ['USER', 'INCIDENT', 'SLA_POLICY'] as const;

const ACTION_LABEL: Record<string, string> = {
  USER_REGISTERED: 'User registered',
  USER_CREATED: 'User created',
  USER_UPDATED: 'User updated',
  INCIDENT_CREATED: 'Incident created',
  INCIDENT_UPDATED: 'Incident updated',
  INCIDENT_ASSIGNED: 'Assignment changed',
  INCIDENT_STATUS_CHANGED: 'Status changed',
  INCIDENT_ESCALATED: 'Incident escalated',
  INCIDENT_SLA_BREACHED: 'SLA breached',
  COMMENT_ADDED: 'Comment added',
  SLA_POLICY_UPDATED: 'SLA policy updated',
};

const ACTION_ICON: Record<string, string> = {
  INCIDENT_CREATED: 'add_circle',
  INCIDENT_UPDATED: 'edit',
  INCIDENT_ASSIGNED: 'person_add',
  INCIDENT_STATUS_CHANGED: 'swap_horiz',
  INCIDENT_ESCALATED: 'trending_up',
  INCIDENT_SLA_BREACHED: 'alarm',
  COMMENT_ADDED: 'chat_bubble',
  USER_REGISTERED: 'person',
  USER_CREATED: 'person',
  USER_UPDATED: 'manage_accounts',
  SLA_POLICY_UPDATED: 'timer',
};

export function auditActionLabel(action: string): string {
  return ACTION_LABEL[action] ?? action.replace(/_/g, ' ').toLowerCase();
}

export function auditActionIcon(action: string): string {
  return ACTION_ICON[action] ?? 'history';
}

function show(v: unknown): string {
  if (v === null || v === undefined) return 'none';
  if (typeof v === 'object') return JSON.stringify(v);
  return String(v);
}

/**
 * Turns an audit `details` object into short human readable lines. Handles the
 * documented shapes ({from,to} and {changes:{field:[old,new]}}) and degrades to
 * "key: value" for anything else.
 */
export function summarizeDetails(details: AuditEventDto['details'] | null | undefined): string[] {
  if (!details || typeof details !== 'object') return [];
  const lines: string[] = [];
  const rest: Record<string, unknown> = { ...details };

  if ('from' in rest || 'to' in rest) {
    lines.push(`${show(rest['from'])} → ${show(rest['to'])}`);
    delete rest['from'];
    delete rest['to'];
  }
  const changes = rest['changes'];
  if (changes && typeof changes === 'object') {
    for (const [field, change] of Object.entries(changes as Record<string, unknown>)) {
      if (Array.isArray(change) && change.length === 2) {
        lines.push(`${field}: ${show(change[0])} → ${show(change[1])}`);
      } else {
        lines.push(`${field}: ${show(change)}`);
      }
    }
    delete rest['changes'];
  }
  for (const [k, v] of Object.entries(rest)) {
    lines.push(`${k}: ${show(v)}`);
  }
  return lines;
}

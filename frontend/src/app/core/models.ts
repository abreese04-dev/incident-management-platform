/**
 * Typed models mirroring docs/api-contract.md exactly.
 * Change the contract first, then this file.
 */

export type Role = 'ADMIN' | 'AGENT' | 'REQUESTER';
export type Status = 'OPEN' | 'IN_PROGRESS' | 'ON_HOLD' | 'RESOLVED' | 'CLOSED';
export type Priority = 'P1' | 'P2' | 'P3' | 'P4';
export type Category = 'NETWORK' | 'HARDWARE' | 'SOFTWARE' | 'ACCESS' | 'SECURITY' | 'OTHER';
export type SlaState = 'ON_TRACK' | 'AT_RISK' | 'BREACHED' | 'MET';
export type NotificationType =
  | 'ASSIGNED'
  | 'STATUS_CHANGED'
  | 'COMMENT_ADDED'
  | 'ESCALATED'
  | 'SLA_BREACHED';

export const ROLES: readonly Role[] = ['ADMIN', 'AGENT', 'REQUESTER'];
export const STATUSES: readonly Status[] = ['OPEN', 'IN_PROGRESS', 'ON_HOLD', 'RESOLVED', 'CLOSED'];
export const OPEN_STATUSES: readonly Status[] = ['OPEN', 'IN_PROGRESS', 'ON_HOLD'];
export const PRIORITIES: readonly Priority[] = ['P1', 'P2', 'P3', 'P4'];
export const CATEGORIES: readonly Category[] = [
  'NETWORK',
  'HARDWARE',
  'SOFTWARE',
  'ACCESS',
  'SECURITY',
  'OTHER',
];

/** Sort fields the backend accepts for GET /api/incidents. Anything else is a 400. */
export const INCIDENT_SORT_FIELDS = [
  'createdAt',
  'updatedAt',
  'priority',
  'status',
  'resolutionDueAt',
] as const;
export type IncidentSortField = (typeof INCIDENT_SORT_FIELDS)[number];

export const STATUS_LABEL: Record<Status, string> = {
  OPEN: 'Open',
  IN_PROGRESS: 'In progress',
  ON_HOLD: 'On hold',
  RESOLVED: 'Resolved',
  CLOSED: 'Closed',
};

export const PRIORITY_LABEL: Record<Priority, string> = {
  P1: 'Critical',
  P2: 'High',
  P3: 'Medium',
  P4: 'Low',
};

export const CATEGORY_LABEL: Record<Category, string> = {
  NETWORK: 'Network',
  HARDWARE: 'Hardware',
  SOFTWARE: 'Software',
  ACCESS: 'Access',
  SECURITY: 'Security',
  OTHER: 'Other',
};

export const ROLE_LABEL: Record<Role, string> = {
  ADMIN: 'Admin',
  AGENT: 'Agent',
  REQUESTER: 'Requester',
};

export const SLA_STATE_LABEL: Record<SlaState, string> = {
  ON_TRACK: 'On track',
  AT_RISK: 'At risk',
  BREACHED: 'Breached',
  MET: 'Met',
};

export interface UserRef {
  id: number;
  fullName: string;
  email: string;
}

export interface UserDto {
  id: number;
  email: string;
  fullName: string;
  role: Role;
  active: boolean;
  createdAt: string;
}

export interface AuthResponse {
  accessToken: string;
  tokenType: 'Bearer';
  /** seconds */
  expiresIn: number;
  user: UserDto;
}

export interface IncidentSummary {
  id: number;
  key: string;
  title: string;
  status: Status;
  priority: Priority;
  category: Category;
  reporter: UserRef;
  assignee: UserRef | null;
  escalationLevel: number;
  resolutionDueAt: string;
  slaState: SlaState;
  slaBreached: boolean;
  createdAt: string;
  updatedAt: string;
  version: number;
}

export interface IncidentDto extends IncidentSummary {
  description: string;
  responseDueAt: string;
  firstResponseAt: string | null;
  resolvedAt: string | null;
  closedAt: string | null;
  resolutionNote: string | null;
}

export interface CommentDto {
  id: number;
  incidentId: number;
  author: UserRef;
  body: string;
  internal: boolean;
  createdAt: string;
}

export interface AuditEventDto {
  id: number;
  /** null = system */
  actor: UserRef | null;
  action: string;
  entityType: string;
  entityId: number;
  details: Record<string, unknown>;
  createdAt: string;
}

export interface NotificationDto {
  id: number;
  type: NotificationType;
  message: string;
  incidentId: number | null;
  read: boolean;
  createdAt: string;
}

export interface SlaPolicyDto {
  priority: Priority;
  responseMinutes: number;
  resolutionMinutes: number;
}

export interface Page<T> {
  content: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface FieldError {
  field: string;
  message: string;
}

export type ErrorCode =
  | 'VALIDATION_FAILED'
  | 'BAD_REQUEST'
  | 'UNAUTHENTICATED'
  | 'FORBIDDEN'
  | 'NOT_FOUND'
  | 'STALE_VERSION'
  | 'INVALID_TRANSITION'
  | 'EMAIL_TAKEN'
  | 'BUSINESS_RULE'
  | 'INTERNAL_ERROR';

/** RFC 9457 problem+json body */
export interface ProblemDetail {
  type?: string;
  title?: string;
  status?: number;
  detail?: string;
  instance?: string;
  code?: ErrorCode | string;
  errors?: FieldError[];
  requestId?: string;
}

export interface AgentWorkload {
  agent: UserRef;
  open: number;
}

export interface DailyVolume {
  /** YYYY-MM-DD UTC */
  date: string;
  created: number;
  resolved: number;
}

export interface AnalyticsSummary {
  windowDays: number;
  generatedAt: string;
  openIncidents: number;
  unassignedIncidents: number;
  breachedOpenIncidents: number;
  createdInWindow: number;
  resolvedInWindow: number;
  slaCompliancePercent: number | null;
  meanTimeToResolveMinutes: number | null;
  meanTimeToRespondMinutes: number | null;
  byStatus: Record<Status, number>;
  byPriority: Record<Priority, number>;
  byCategory: Record<Category, number>;
  dailyVolume: DailyVolume[];
  agentWorkload: AgentWorkload[];
}

export type IncidentEventType =
  | 'CREATED'
  | 'UPDATED'
  | 'ASSIGNED'
  | 'STATUS_CHANGED'
  | 'ESCALATED'
  | 'COMMENTED'
  | 'SLA_BREACHED';

export interface IncidentEvent {
  type: IncidentEventType;
  incidentId: number;
  key: string;
  status: Status;
  priority: Priority;
  assigneeId: number | null;
  version: number;
  actorId: number | null;
  occurredAt: string;
}

export function isStaffRole(role: Role | null | undefined): boolean {
  return role === 'ADMIN' || role === 'AGENT';
}

import { AuthResponse, IncidentSummary, Role, UserDto } from '../app/core/models';

export function user(role: Role = 'AGENT', id = 7): UserDto {
  return {
    id,
    email: `${role.toLowerCase()}${id}@ims.dev`,
    fullName: `Test ${role}`,
    role,
    active: true,
    createdAt: '2026-01-01T00:00:00Z',
  };
}

export function authResponse(token = 'tok-1', role: Role = 'AGENT', expiresIn = 900): AuthResponse {
  return { accessToken: token, tokenType: 'Bearer', expiresIn, user: user(role) };
}

export function incident(overrides: Partial<IncidentSummary> = {}): IncidentSummary {
  return {
    id: 1,
    key: 'INC-1',
    title: 'Printer on fire',
    status: 'OPEN',
    priority: 'P2',
    category: 'HARDWARE',
    reporter: { id: 3, fullName: 'Riley', email: 'riley@ims.dev' },
    assignee: null,
    escalationLevel: 0,
    resolutionDueAt: '2026-12-05T18:00:00Z',
    slaState: 'ON_TRACK',
    slaBreached: false,
    createdAt: '2026-12-05T12:00:00Z',
    updatedAt: '2026-12-05T12:00:00Z',
    version: 0,
    ...overrides,
  };
}

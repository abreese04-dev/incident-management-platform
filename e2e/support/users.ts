export const PASSWORD = 'Demo123!';

export type RoleName = 'admin' | 'alex' | 'sam' | 'jordan' | 'riley' | 'morgan';

export interface DemoUser {
  email: string;
  fullName: string;
  role: 'ADMIN' | 'AGENT' | 'REQUESTER';
}

/** Seeded demo accounts (see docs/api-contract.md and the demo content in the backend). */
export const USERS: Record<RoleName, DemoUser> = {
  admin: { email: 'admin@ims.dev', fullName: 'Admin', role: 'ADMIN' },
  alex: { email: 'alex.agent@ims.dev', fullName: 'Alex', role: 'AGENT' },
  sam: { email: 'sam.agent@ims.dev', fullName: 'Sam', role: 'AGENT' },
  jordan: { email: 'jordan.agent@ims.dev', fullName: 'Jordan', role: 'AGENT' },
  riley: { email: 'riley@ims.dev', fullName: 'Riley', role: 'REQUESTER' },
  morgan: { email: 'morgan@ims.dev', fullName: 'Morgan', role: 'REQUESTER' },
};

export const ROLE_NAMES = Object.keys(USERS) as RoleName[];

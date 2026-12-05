import { APIRequestContext, APIResponse, expect, request } from '@playwright/test';
import { existsSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import { PASSWORD, RoleName, USERS } from './users';

export const AUTH_DIR = join(__dirname, '..', '.auth');
export const TOKENS_FILE = join(AUTH_DIR, 'tokens.json');

export const baseURL = process.env.E2E_BASE_URL ?? 'http://localhost:8088';

export interface AuthResult {
  accessToken: string;
  user: { id: number; email: string; fullName: string; role: string };
}

export interface Incident {
  id: number;
  key: string;
  title: string;
  status: string;
  priority: string;
  category: string;
  version: number;
  assignee: { id: number; fullName: string } | null;
  reporter: { id: number; fullName: string };
}

/**
 * POST /api/auth/login. nginx limits credential endpoints to 30/min per IP, so a 429 is retried a few times
 * with a short back-off (this is test infrastructure, not an assertion).
 */
export async function loginRequest(
  api: APIRequestContext,
  email: string,
  password = PASSWORD,
): Promise<APIResponse> {
  let res = await api.post('/api/auth/login', { data: { email, password } });
  for (let attempt = 0; res.status() === 429 && attempt < 8; attempt++) {
    await new Promise((r) => setTimeout(r, 1500 + attempt * 500));
    res = await api.post('/api/auth/login', { data: { email, password } });
  }
  return res;
}

type TokenMap = Partial<Record<RoleName, AuthResult>>;
const tokenCache: TokenMap = {};

function readTokens(): TokenMap {
  return existsSync(TOKENS_FILE) ? (JSON.parse(readFileSync(TOKENS_FILE, 'utf8')) as TokenMap) : {};
}

/** Access tokens captured by the setup project (valid for 15 minutes), cached per worker. */
export function tokenFor(role: RoleName): AuthResult {
  const cached = (tokenCache[role] ??= readTokens()[role]);
  if (!cached) throw new Error(`No token for ${role}: did the setup project run?`);
  return cached;
}

/** An API client authenticated as the given demo user, for test data set-up (not for what is under test). */
export async function apiAs(role: RoleName): Promise<APIRequestContext> {
  return request.newContext({
    baseURL,
    extraHTTPHeaders: { Authorization: `Bearer ${tokenFor(role).accessToken}` },
  });
}

export function uniqueTitle(prefix: string): string {
  return `${prefix} ${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 6)}`;
}

export async function createIncident(
  role: RoleName,
  data: Partial<{ title: string; description: string; priority: string; category: string }> = {},
): Promise<Incident> {
  const api = await apiAs(role);
  try {
    const res = await api.post('/api/incidents', {
      data: {
        title: data.title ?? uniqueTitle('E2E incident'),
        description: data.description ?? 'Created by the Playwright suite.',
        priority: data.priority ?? 'P3',
        category: data.category ?? 'SOFTWARE',
      },
    });
    expect(res.status(), await res.text()).toBe(201);
    return (await res.json()) as Incident;
  } finally {
    await api.dispose();
  }
}

/** Runs an incident mutation through the API as a given user, for example to make another client's view stale. */
export async function mutateIncident(
  role: RoleName,
  path: string,
  data: Record<string, unknown>,
  method: 'POST' | 'PATCH' = 'POST',
): Promise<Incident> {
  const api = await apiAs(role);
  try {
    const url = `/api/incidents/${path}`;
    const res = method === 'POST' ? await api.post(url, { data }) : await api.patch(url, { data });
    expect(res.status(), await res.text()).toBe(200);
    return (await res.json()) as Incident;
  } finally {
    await api.dispose();
  }
}

export async function userId(role: RoleName): Promise<number> {
  return tokenFor(role).user.id;
}

export function emailOf(role: RoleName): string {
  return USERS[role].email;
}

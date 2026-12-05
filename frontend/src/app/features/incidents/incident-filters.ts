import { Params } from '@angular/router';
import { IncidentQuery } from '../../core/api/incident.api';
import {
  CATEGORIES,
  Category,
  INCIDENT_SORT_FIELDS,
  IncidentSortField,
  PRIORITIES,
  Priority,
  STATUSES,
  Status,
} from '../../core/models';

export type SortDir = 'asc' | 'desc';

export interface IncidentFilters {
  q: string;
  status: Status[];
  priority: Priority[];
  category: Category | null;
  /** "My queue": assigneeId = current user */
  mine: boolean;
  unassigned: boolean;
  breached: boolean;
  sort: IncidentSortField;
  dir: SortDir;
  /** 0-based */
  page: number;
  size: number;
}

export const DEFAULT_PAGE_SIZE = 20;
export const PAGE_SIZE_OPTIONS = [10, 20, 50, 100] as const;

export const DEFAULT_FILTERS: Readonly<IncidentFilters> = {
  q: '',
  status: [],
  priority: [],
  category: null,
  mine: false,
  unassigned: false,
  breached: false,
  sort: 'createdAt',
  dir: 'desc',
  page: 0,
  size: DEFAULT_PAGE_SIZE,
};

function list(value: unknown): string[] {
  if (value === undefined || value === null) return [];
  const raw = Array.isArray(value) ? value : [value];
  // Accept both repeated keys (?status=A&status=B) and comma lists (?status=A,B).
  return raw.flatMap((v) => String(v).split(',')).map((v) => v.trim()).filter(Boolean);
}

function pick<T extends string>(values: string[], allowed: readonly T[]): T[] {
  const set = new Set<string>(allowed);
  return [...new Set(values)].filter((v): v is T => set.has(v));
}

function bool(value: unknown): boolean {
  const v = Array.isArray(value) ? value[0] : value;
  return v === 'true' || v === '1' || v === true;
}

function int(value: unknown, fallback: number, min: number, max: number): number {
  const v = Array.isArray(value) ? value[0] : value;
  const n = Number.parseInt(String(v ?? ''), 10);
  return Number.isFinite(n) ? Math.min(max, Math.max(min, n)) : fallback;
}

/** URL query params -> validated filters. Unknown/invalid values fall back to defaults (sort is whitelisted). */
export function filtersFromParams(params: Params): IncidentFilters {
  const sortRaw = list(params['sort'])[0];
  const sort = (INCIDENT_SORT_FIELDS as readonly string[]).includes(sortRaw ?? '')
    ? (sortRaw as IncidentSortField)
    : DEFAULT_FILTERS.sort;
  const dirRaw = list(params['dir'])[0];
  const dir: SortDir = dirRaw === 'asc' || dirRaw === 'desc' ? dirRaw : DEFAULT_FILTERS.dir;
  const category = pick(list(params['category']), CATEGORIES)[0] ?? null;
  const qRaw = Array.isArray(params['q']) ? params['q'][0] : params['q'];
  const q = qRaw === undefined || qRaw === null ? '' : String(qRaw);
  return {
    q: q.trim(),
    status: pick(list(params['status']), STATUSES),
    priority: pick(list(params['priority']), PRIORITIES),
    category,
    mine: bool(params['mine']),
    unassigned: bool(params['unassigned']),
    breached: bool(params['breached']),
    sort,
    dir,
    page: int(params['page'], 0, 0, 1_000_000),
    size: int(params['size'], DEFAULT_PAGE_SIZE, 1, 100),
  };
}

/** Filters -> URL query params. Defaults are omitted so URLs stay short and canonical. */
export function filtersToParams(f: IncidentFilters): Params {
  const p: Params = {};
  if (f.q) p['q'] = f.q;
  if (f.status.length) p['status'] = f.status;
  if (f.priority.length) p['priority'] = f.priority;
  if (f.category) p['category'] = f.category;
  if (f.mine) p['mine'] = '1';
  if (f.unassigned) p['unassigned'] = '1';
  if (f.breached) p['breached'] = '1';
  if (f.sort !== DEFAULT_FILTERS.sort) p['sort'] = f.sort;
  if (f.dir !== DEFAULT_FILTERS.dir) p['dir'] = f.dir;
  if (f.page > 0) p['page'] = String(f.page);
  if (f.size !== DEFAULT_PAGE_SIZE) p['size'] = String(f.size);
  return p;
}

/** Filters -> API query. "My queue" becomes assigneeId=<current user id>. */
export function filtersToQuery(f: IncidentFilters, currentUserId: number | null): IncidentQuery {
  return {
    q: f.q || undefined,
    status: f.status,
    priority: f.priority,
    category: f.category,
    assigneeId: f.mine && currentUserId !== null ? currentUserId : null,
    unassigned: f.unassigned,
    breached: f.breached,
    page: f.page,
    size: f.size,
    sort: `${f.sort},${f.dir}`,
  };
}

/** Number of active (non-default) filter criteria, excluding sort and paging. */
export function activeFilterCount(f: IncidentFilters): number {
  return (
    (f.q ? 1 : 0) +
    (f.status.length ? 1 : 0) +
    (f.priority.length ? 1 : 0) +
    (f.category ? 1 : 0) +
    (f.mine ? 1 : 0) +
    (f.unassigned ? 1 : 0) +
    (f.breached ? 1 : 0)
  );
}

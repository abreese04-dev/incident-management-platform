import {
  DEFAULT_FILTERS,
  IncidentFilters,
  activeFilterCount,
  filtersFromParams,
  filtersToParams,
  filtersToQuery,
} from './incident-filters';

describe('incident filters <-> URL params', () => {
  it('empty params produce the defaults', () => {
    expect(filtersFromParams({})).toEqual(DEFAULT_FILTERS);
  });

  it('defaults serialize to an empty query string', () => {
    expect(filtersToParams(DEFAULT_FILTERS)).toEqual({});
  });

  it('parses every filter from the URL', () => {
    const f = filtersFromParams({
      q: 'vpn down',
      status: ['OPEN', 'ON_HOLD'],
      priority: 'P1',
      category: 'NETWORK',
      mine: '1',
      unassigned: 'true',
      breached: '1',
      sort: 'priority',
      dir: 'asc',
      page: '3',
      size: '50',
    });
    expect(f).toEqual({
      q: 'vpn down',
      status: ['OPEN', 'ON_HOLD'],
      priority: ['P1'],
      category: 'NETWORK',
      mine: true,
      unassigned: true,
      breached: true,
      sort: 'priority',
      dir: 'asc',
      page: 3,
      size: 50,
    });
  });

  it('round-trips: params -> filters -> params', () => {
    const params = {
      q: 'a, b',
      status: ['OPEN', 'RESOLVED'],
      priority: ['P2', 'P3'],
      category: 'SECURITY',
      mine: '1',
      sort: 'resolutionDueAt',
      dir: 'asc',
      page: '2',
      size: '10',
    };
    expect(filtersToParams(filtersFromParams(params))).toEqual(params);
  });

  it('accepts comma separated lists and de-duplicates', () => {
    expect(filtersFromParams({ status: 'OPEN,OPEN,CLOSED' }).status).toEqual(['OPEN', 'CLOSED']);
  });

  it('drops values that are not in the allowed enums', () => {
    const f = filtersFromParams({ status: ['OPEN', 'BOGUS'], priority: 'P9', category: 'NOPE' });
    expect(f.status).toEqual(['OPEN']);
    expect(f.priority).toEqual([]);
    expect(f.category).toBeNull();
  });

  it('only whitelisted sort fields are accepted (others would be a 400)', () => {
    expect(filtersFromParams({ sort: 'title' }).sort).toBe('createdAt');
    expect(filtersFromParams({ sort: 'reporter.password' }).sort).toBe('createdAt');
    expect(filtersFromParams({ sort: 'updatedAt' }).sort).toBe('updatedAt');
    expect(filtersFromParams({ dir: 'sideways' }).dir).toBe('desc');
  });

  it('clamps page and size to sane values', () => {
    expect(filtersFromParams({ page: '-4' }).page).toBe(0);
    expect(filtersFromParams({ page: 'abc' }).page).toBe(0);
    expect(filtersFromParams({ size: '5000' }).size).toBe(100);
    expect(filtersFromParams({ size: '0' }).size).toBe(1);
  });

  it('omits default sort/page/size from the URL but keeps non-defaults', () => {
    const f: IncidentFilters = { ...DEFAULT_FILTERS, sort: 'status', page: 1, q: 'x' };
    expect(filtersToParams(f)).toEqual({ q: 'x', sort: 'status', page: '1' });
  });

  it('counts active criteria without sort/paging', () => {
    expect(activeFilterCount(DEFAULT_FILTERS)).toBe(0);
    expect(activeFilterCount({ ...DEFAULT_FILTERS, q: 'x', status: ['OPEN'], mine: true, page: 4, sort: 'status' })).toBe(3);
  });
});

describe('filtersToQuery (API mapping)', () => {
  it('maps "My queue" to assigneeId = current user and builds sort=field,dir', () => {
    const q = filtersToQuery({ ...DEFAULT_FILTERS, mine: true, sort: 'priority', dir: 'asc', page: 2, size: 20 }, 42);
    expect(q.assigneeId).toBe(42);
    expect(q.sort).toBe('priority,asc');
    expect(q.page).toBe(2);
    expect(q.size).toBe(20);
  });

  it('does not set assigneeId without the toggle', () => {
    expect(filtersToQuery(DEFAULT_FILTERS, 42).assigneeId).toBeNull();
  });

  it('passes through unassigned, breached, enums and search text', () => {
    const q = filtersToQuery(
      { ...DEFAULT_FILTERS, q: 'mail', status: ['OPEN'], priority: ['P1', 'P2'], category: 'ACCESS', unassigned: true, breached: true },
      1,
    );
    expect(q).toMatchObject({
      q: 'mail',
      status: ['OPEN'],
      priority: ['P1', 'P2'],
      category: 'ACCESS',
      unassigned: true,
      breached: true,
      sort: 'createdAt,desc',
    });
  });
});

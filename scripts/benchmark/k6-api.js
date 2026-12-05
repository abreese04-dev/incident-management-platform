// k6 load test for the IMS API. Runs inside the compose network (see run.sh).
//   SCENARIO=mixed      read-heavy mix + concurrent writers (default)
//   SCENARIO=analytics  dashboard endpoint only (use for cache on/off comparison)
import http from 'k6/http';
import { check, fail } from 'k6';

const BASE = __ENV.BASE_URL || 'http://web';
const VUS = Number(__ENV.VUS || 50);
const DURATION = __ENV.DURATION || '60s';
const SCENARIO = __ENV.SCENARIO || 'mixed';
const NAMES = ['list', 'search', 'filter', 'detail', 'analytics', 'create', 'comment'];

const scenarios = SCENARIO === 'analytics'
  ? { analytics: { executor: 'constant-vus', vus: VUS, duration: DURATION, exec: 'analyticsOnly' } }
  : {
      reads: { executor: 'constant-vus', vus: VUS, duration: DURATION, exec: 'readMix' },
      writes: { executor: 'constant-vus', vus: Math.max(1, Math.round(VUS / 10)), duration: DURATION, exec: 'writes' },
    };

// One threshold per endpoint name makes k6 report per-endpoint latency in the summary.
const thresholds = { http_req_failed: ['rate<0.01'] };
for (const n of NAMES) {
  thresholds[`http_req_duration{name:${n}}`] = ['p(95)<5000'];
  thresholds[`http_reqs{name:${n}}`] = ['count>=0'];
}

export const options = { scenarios, thresholds, summaryTrendStats: ['avg', 'med', 'p(90)', 'p(95)', 'p(99)', 'max'] };

export function setup() {
  const res = http.post(`${BASE}/api/auth/login`, JSON.stringify({ email: 'alex.agent@ims.dev', password: 'Demo123!' }),
    { headers: { 'Content-Type': 'application/json' } });
  if (res.status !== 200) fail(`login failed: ${res.status} ${res.body}`);
  const token = res.json('accessToken');
  const page = http.get(`${BASE}/api/incidents?size=100&sort=createdAt,desc`, { headers: { Authorization: `Bearer ${token}` } });
  return { token, ids: page.json('content').map((i) => i.id) };
}

const params = (data, name) => ({ headers: { Authorization: `Bearer ${data.token}`, 'Content-Type': 'application/json' }, tags: { name } });
const pick = (arr) => arr[Math.floor(Math.random() * arr.length)];
const ok = (res) => check(res, { 'status is 2xx': (r) => r.status >= 200 && r.status < 300 });

export function readMix(data) {
  const r = Math.random();
  if (r < 0.35) ok(http.get(`${BASE}/api/incidents?page=${Math.floor(Math.random() * 50)}&size=20&sort=createdAt,desc`, params(data, 'list')));
  else if (r < 0.55) ok(http.get(`${BASE}/api/incidents?q=${pick(['vpn', 'printer', 'sso', 'disk', 'outlook'])}&size=20`, params(data, 'search')));
  else if (r < 0.75) ok(http.get(`${BASE}/api/incidents?status=OPEN&status=IN_PROGRESS&priority=${pick(['P1', 'P2', 'P3', 'P4'])}&size=20`, params(data, 'filter')));
  else if (r < 0.95) ok(http.get(`${BASE}/api/incidents/${pick(data.ids)}`, params(data, 'detail')));
  else ok(http.get(`${BASE}/api/analytics/summary?days=30`, params(data, 'analytics')));
}

export function writes(data) {
  ok(http.post(`${BASE}/api/incidents`, JSON.stringify({
    title: `Load test incident ${__VU}-${__ITER}`, description: 'Created by the k6 benchmark.',
    priority: pick(['P2', 'P3', 'P4']), category: pick(['NETWORK', 'SOFTWARE', 'HARDWARE']),
  }), params(data, 'create')));
  ok(http.post(`${BASE}/api/incidents/${pick(data.ids)}/comments`,
    JSON.stringify({ body: 'k6 benchmark comment', internal: true }), params(data, 'comment')));
}

export function analyticsOnly(data) {
  ok(http.get(`${BASE}/api/analytics/summary?days=30`, params(data, 'analytics')));
}

export function handleSummary(data) {
  const rows = [];
  for (const n of NAMES) {
    const m = data.metrics[`http_req_duration{name:${n}}`];
    const c = data.metrics[`http_reqs{name:${n}}`];
    if (!m || !m.values || m.values.count === 0 && !c) continue;
    const v = m.values;
    rows.push(`| ${n} | ${c ? c.values.count : ''} | ${v.med.toFixed(1)} | ${v['p(95)'].toFixed(1)} | ${v['p(99)'].toFixed(1)} | ${v.max.toFixed(1)} |`);
  }
  const reqs = data.metrics.http_reqs.values;
  const failed = data.metrics.http_req_failed.values.rate;
  const md = [
    `Scenario: ${SCENARIO}, ${VUS} VUs, ${DURATION}. Total ${reqs.count} requests, ${reqs.rate.toFixed(1)} req/s, error rate ${(failed * 100).toFixed(2)}%`,
    '', '| endpoint | requests | p50 ms | p95 ms | p99 ms | max ms |', '|---|---|---|---|---|---|', ...rows, '',
  ].join('\n');
  return { stdout: md + '\n', [`/results/k6-${SCENARIO}.json`]: JSON.stringify(data, null, 2), [`/results/k6-${SCENARIO}.md`]: md };
}

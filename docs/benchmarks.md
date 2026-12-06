# Benchmarks

Every number here was produced by `scripts/benchmark/run.sh` (raw summaries in `scripts/benchmark/results/`). They are **single-machine measurements**, useful for relative comparisons (index vs no index, cache vs no cache) and as a sanity check of the design. They are **not** capacity claims for a production deployment.

## Environment

| | |
|---|---|
| Date | 2026-12-05 |
| Host | AMD Ryzen 9 6900HS laptop, 16 vCPU / 13 GiB visible to Docker (WSL2) |
| Topology | nginx → **2 API instances** (768 MiB limit each) → PostgreSQL 17 + Redis 7, all on the same host as the load generator (k6) |
| Data | 100,261 incidents (100k synthetic via `seed-bulk.sql` + the demo seed) |
| Load | k6 (`k6-api.js`), JWT-authenticated as an agent, inside the compose network through nginx |

Load generator, proxy, two JVMs, Postgres and Redis share one laptop, so absolute latencies under load are pessimistic. The relative comparisons are the meaningful part.

## 1. Search: trigram GIN index vs sequential scan

`EXPLAIN (ANALYZE, BUFFERS)` of the exact predicate the API generates (`lower(title) LIKE '%term%' OR lower(description) LIKE '%term%'`, newest 20). The indexes are dropped inside a rolled-back transaction for the "without" case (`search-explain.sql`).

| Query (100k rows) | With `pg_trgm` GIN indexes | Without (parallel seq scan) |
|---|---|---|
| Selective term (1 match) | **6.8 ms** (BitmapOr of both trigram indexes) | 87.4 ms |
| Common term (~10% of rows) | **2.5 ms** (planner walks `ix_incidents_created` and stops after 20 matches) | 76.2 ms |

The selective search is about **13x faster** with the index. For a common term the planner doesn't use the trigram index at all. Scanning the `created_at` index newest-first finds 20 matches almost immediately, which shows why the composite and sort indexes matter as much as the search index.

## 2. Analytics: Redis cache (30s TTL) vs no cache

`GET /api/analytics/summary?days=30` (4 aggregate SQL queries over 100k incidents), 20 VUs for 30s. The cache-off run restarts both APIs with `SPRING_CACHE_TYPE=none`.

| | Throughput | p50 | p95 | p99 |
|---|---|---|---|---|
| Cache **on** | **3,624 req/s** | **4.3 ms** | **11.0 ms** | 15.6 ms |
| Cache **off** | 29.3 req/s | 650 ms | 888 ms | 1,102 ms |

That is about **124x throughput** and a 150x lower median. The cache-on max (1.4 s) is the cold miss that populates the entry. This is the quantitative case for ADR 8: dashboards tolerate 30s staleness, and the aggregation is the most expensive query in the system.

## 3. API latency: single user vs 50 concurrent users

Read mix: 35% list pages (random page 0-49), 20% search, 20% status+priority filter, 20% detail, 5% analytics. Concurrently, writer VUs (VUs/10) create incidents and post comments. Error rate was **0.00%** in all runs.

| Endpoint | Baseline p50 / p95 (1 reader + 1 writer VU) | Load p50 / p95 (50 reader + 5 writer VUs) |
|---|---|---|
| List (paged, sorted) | 38 / 50 ms | 173 / 410 ms |
| Search | 42 / 123 ms | 181 / 396 ms |
| Filter (status + priority) | 60 / 75 ms | 259 / 498 ms |
| Detail | 8 / 12 ms | 104 / 347 ms |
| Analytics (cached) | 7 / 76 ms | 11 / 35 ms |
| Create incident (transaction + audit + event) | 16 / 23 ms | 137 / 402 ms |
| Post comment | 16 / 25 ms | 125 / 367 ms |
| **Throughput** | 79 req/s | **295 req/s**, 0 errors |

**Reading the numbers honestly:**
- Under 50 VUs the host is CPU-bound: k6, nginx, two JVMs and Postgres share 16 vCPUs. Latency grows about 4-10x while throughput grows about 3.7x.
- List and filter cost more than detail mainly because of the `count(*)` behind `totalElements` on a 100k-row table. The next optimisation would be keyset pagination, or an estimated count for deep pages.
- Write latency includes the audit row, the notification rows and the after-commit Redis publish, all in one transaction.

## Reproduce

```bash
docker compose up -d --build --wait          # from the repo root (inside WSL/Linux)
bash scripts/benchmark/run.sh 100000         # seeds 100k incidents, then runs everything above
```
`run.sh` prints the machine specs first. Never quote a number without them.

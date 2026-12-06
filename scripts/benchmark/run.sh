#!/usr/bin/env bash
# Reproducible benchmark run against the local docker compose stack. Run inside WSL/Linux from the repo root:
#   bash scripts/benchmark/run.sh [incident_count]
# Writes results to scripts/benchmark/results/. Prints machine info so numbers are never quoted without context.
set -euo pipefail
N="${1:-100000}"
OUT=scripts/benchmark/results
mkdir -p "$OUT"
NET=ims_default
k6() { docker run --rm --network "$NET" -v "$PWD/scripts/benchmark:/scripts:ro" -v "$PWD/$OUT:/results" \
         -e BASE_URL=http://web "$@" grafana/k6:latest run --quiet /scripts/k6-api.js; }

{
  echo "date: $(date -u +%FT%TZ)"
  echo "cpu: $(grep -m1 'model name' /proc/cpuinfo | cut -d: -f2 | xargs) ($(nproc) vCPU visible to Docker)"
  echo "memory: $(free -g | awk '/Mem:/{print $2}') GiB"
  echo "docker: $(docker --version)"
  echo "topology: nginx -> 2 API instances (768 MiB limit each) -> Postgres 17 + Redis 7, all on one host"
} | tee "$OUT/environment.txt"

echo "== seeding $N synthetic incidents"
docker compose exec -T postgres psql -q -U ims -d ims -v n="$N" < scripts/benchmark/seed-bulk.sql | tee "$OUT/seed.txt"

echo "== search query plans"
docker compose exec -T postgres psql -U ims -d ims < scripts/benchmark/search-explain.sql > "$OUT/search-explain.txt"
grep -E "===|Execution Time" "$OUT/search-explain.txt"

echo "== warm-up"
k6 -e SCENARIO=mixed -e VUS=10 -e DURATION=20s > /dev/null

echo "== single-user baseline (1 VU: latency without contention)"
k6 -e SCENARIO=mixed -e VUS=1 -e DURATION=30s
mv "$OUT/k6-mixed.md" "$OUT/k6-baseline.md"; mv "$OUT/k6-mixed.json" "$OUT/k6-baseline.json"

echo "== mixed read/write load"
k6 -e SCENARIO=mixed -e VUS="${VUS:-50}" -e DURATION="${DURATION:-60s}"

echo "== analytics endpoint, Redis cache ON"
k6 -e SCENARIO=analytics -e VUS=20 -e DURATION=30s
mv "$OUT/k6-analytics.md" "$OUT/k6-analytics-cache-on.md"; mv "$OUT/k6-analytics.json" "$OUT/k6-analytics-cache-on.json"

echo "== analytics endpoint, cache OFF (restart APIs with SPRING_CACHE_TYPE=none)"
SPRING_CACHE_TYPE=none docker compose up -d --wait api-1 api-2 > /dev/null
k6 -e SCENARIO=analytics -e VUS=20 -e DURATION=30s
mv "$OUT/k6-analytics.md" "$OUT/k6-analytics-cache-off.md"; mv "$OUT/k6-analytics.json" "$OUT/k6-analytics-cache-off.json"
docker compose up -d --wait api-1 api-2 > /dev/null   # restore default (cache on)
echo "results in $OUT"

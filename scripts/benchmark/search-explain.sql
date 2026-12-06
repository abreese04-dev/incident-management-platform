-- Compares search query plans with and without the trigram GIN indexes. The indexes are dropped inside a
-- transaction that is rolled back, so nothing changes. Same predicate shape the API generates.
-- Two terms: a selective one (matches ~1 row) and a common one (~10% of rows), to show where the index helps.
\set ON_ERROR_STOP on
\pset pager off

\echo '=== [selective term "(42424)"] WITH trigram GIN indexes ==='
EXPLAIN (ANALYZE, BUFFERS, COSTS OFF, SUMMARY ON)
SELECT id FROM incidents
WHERE lower(title) LIKE '%(42424)%' ESCAPE '\' OR lower(description) LIKE '%(42424)%' ESCAPE '\'
ORDER BY created_at DESC LIMIT 20;

\echo '=== [common term "phishing"] WITH trigram GIN indexes ==='
EXPLAIN (ANALYZE, BUFFERS, COSTS OFF, SUMMARY ON)
SELECT id FROM incidents
WHERE lower(title) LIKE '%phishing%' ESCAPE '\' OR lower(description) LIKE '%phishing%' ESCAPE '\'
ORDER BY created_at DESC LIMIT 20;

BEGIN;
DROP INDEX ix_incidents_title_trgm;
DROP INDEX ix_incidents_description_trgm;

\echo '=== [selective term "(42424)"] WITHOUT trigram indexes ==='
EXPLAIN (ANALYZE, BUFFERS, COSTS OFF, SUMMARY ON)
SELECT id FROM incidents
WHERE lower(title) LIKE '%(42424)%' ESCAPE '\' OR lower(description) LIKE '%(42424)%' ESCAPE '\'
ORDER BY created_at DESC LIMIT 20;

\echo '=== [common term "phishing"] WITHOUT trigram indexes ==='
EXPLAIN (ANALYZE, BUFFERS, COSTS OFF, SUMMARY ON)
SELECT id FROM incidents
WHERE lower(title) LIKE '%phishing%' ESCAPE '\' OR lower(description) LIKE '%phishing%' ESCAPE '\'
ORDER BY created_at DESC LIMIT 20;
ROLLBACK;

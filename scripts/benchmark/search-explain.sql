-- Compares the search query plan with and without the trigram indexes (dropped inside a
-- transaction that is rolled back, so nothing changes). Same predicate shape the API generates.
\set ON_ERROR_STOP on
\echo '=== WITH trigram GIN indexes ==='
EXPLAIN (ANALYZE, BUFFERS, COSTS OFF, SUMMARY ON)
SELECT id FROM incidents
WHERE lower(title) LIKE '%phishing%' ESCAPE '\' OR lower(description) LIKE '%phishing%' ESCAPE '\'
ORDER BY created_at DESC LIMIT 20;

BEGIN;
DROP INDEX ix_incidents_title_trgm;
DROP INDEX ix_incidents_description_trgm;
\echo '=== WITHOUT trigram indexes (sequential scan) ==='
EXPLAIN (ANALYZE, BUFFERS, COSTS OFF, SUMMARY ON)
SELECT id FROM incidents
WHERE lower(title) LIKE '%phishing%' ESCAPE '\' OR lower(description) LIKE '%phishing%' ESCAPE '\'
ORDER BY created_at DESC LIMIT 20;
ROLLBACK;

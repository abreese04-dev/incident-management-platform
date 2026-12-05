-- Synthetic data for benchmarks ONLY (never run against a real environment).
-- Usage: psql -v n=100000 -f seed-bulk.sql   (requires the demo users to exist)
\set ON_ERROR_STOP on
WITH req AS (SELECT array_agg(id) AS ids FROM users WHERE role = 'REQUESTER'),
     staff AS (SELECT array_agg(id) AS ids FROM users WHERE role IN ('AGENT', 'ADMIN')),
     base AS (
       SELECT g,
              now() - random() * interval '90 days' AS created,
              (ARRAY['OPEN','IN_PROGRESS','ON_HOLD','RESOLVED','CLOSED'])[1 + floor(random() * 5)::int] AS status,
              (ARRAY['P1','P2','P3','P4'])[1 + floor(random() * 4)::int] AS priority,
              random() AS r
       FROM generate_series(1, :n) AS g)
INSERT INTO incidents (title, description, status, priority, category, reporter_id, assignee_id,
                       escalation_level, response_due_at, resolution_due_at, first_response_at,
                       resolved_at, closed_at, resolution_note, sla_breached, created_at, updated_at)
SELECT (ARRAY['VPN disconnects every few minutes', 'Laptop will not boot after update', 'Outlook not syncing mailbox',
              'Printer on floor 3 offline', 'Password reset request', 'Disk space critically low on build server',
              'SSO login redirect loop', 'Wi-Fi slow in conference rooms', 'Database connection timeouts in billing app',
              'Suspicious phishing email reported'])[1 + (b.g % 10)] || ' (' || b.g || ')',
       'Synthetic benchmark incident ' || b.g || '. Ref ' || md5(b.g::text),
       b.status, b.priority,
       (ARRAY['NETWORK','HARDWARE','SOFTWARE','ACCESS','SECURITY','OTHER'])[1 + (b.g % 6)],
       req.ids[1 + (b.g % array_length(req.ids, 1))],
       CASE WHEN b.status = 'OPEN' AND b.r < 0.5 THEN NULL ELSE staff.ids[1 + (b.g % array_length(staff.ids, 1))] END,
       CASE WHEN b.r < 0.05 THEN 1 ELSE 0 END,
       b.created + make_interval(mins => p.response_minutes),
       b.created + make_interval(mins => p.resolution_minutes),
       CASE WHEN b.status <> 'OPEN' THEN b.created + make_interval(mins => (p.response_minutes * b.r)::int) END,
       CASE WHEN b.status IN ('RESOLVED','CLOSED') THEN b.created + make_interval(mins => (p.resolution_minutes * 1.3 * b.r)::int + 1) END,
       CASE WHEN b.status = 'CLOSED' THEN b.created + make_interval(mins => (p.resolution_minutes * 1.3 * b.r)::int + 60) END,
       CASE WHEN b.status IN ('RESOLVED','CLOSED') THEN 'Resolved during benchmark seeding.' END,
       b.r > 0.77,
       b.created, b.created
FROM base b
JOIN sla_policies p ON p.priority = b.priority
CROSS JOIN req CROSS JOIN staff;

ANALYZE incidents;
SELECT count(*) AS total_incidents FROM incidents;

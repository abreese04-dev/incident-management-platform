-- V1: core schema for the IT Incident & Support Management Platform.
-- Conventions: BIGINT identity PKs, TIMESTAMPTZ for all instants, enums stored as VARCHAR + CHECK
-- (readable in psql, no ALTER TYPE pain when values are added).

CREATE EXTENSION IF NOT EXISTS pg_trgm;

-- ---------------------------------------------------------------- users & auth
CREATE TABLE users (
    id            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    email         VARCHAR(254) NOT NULL UNIQUE,          -- stored lower-cased by the application
    password_hash VARCHAR(100) NOT NULL,                 -- BCrypt
    full_name     VARCHAR(100) NOT NULL,
    role          VARCHAR(20)  NOT NULL CHECK (role IN ('ADMIN', 'AGENT', 'REQUESTER')),
    active        BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX ix_users_role_active ON users (role, active);

-- Opaque refresh tokens; only the SHA-256 hash is stored. Rotation on every use;
-- presenting an already-revoked token revokes the whole family (theft detection).
CREATE TABLE refresh_tokens (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id     BIGINT      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    token_hash  CHAR(64)    NOT NULL UNIQUE,
    family_id   UUID        NOT NULL,
    expires_at  TIMESTAMPTZ NOT NULL,
    revoked_at  TIMESTAMPTZ,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_refresh_tokens_user ON refresh_tokens (user_id);
CREATE INDEX ix_refresh_tokens_family ON refresh_tokens (family_id);

-- ---------------------------------------------------------------- SLA policies
CREATE TABLE sla_policies (
    priority           VARCHAR(2)  PRIMARY KEY CHECK (priority IN ('P1', 'P2', 'P3', 'P4')),
    response_minutes   INT         NOT NULL CHECK (response_minutes > 0),
    resolution_minutes INT         NOT NULL CHECK (resolution_minutes > 0),
    updated_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    CHECK (resolution_minutes >= response_minutes)
);
INSERT INTO sla_policies (priority, response_minutes, resolution_minutes) VALUES
    ('P1', 15, 240),
    ('P2', 60, 480),
    ('P3', 240, 1440),
    ('P4', 480, 4320);

-- ---------------------------------------------------------------- incidents
CREATE TABLE incidents (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    title             VARCHAR(200) NOT NULL,
    description       TEXT         NOT NULL,
    status            VARCHAR(20)  NOT NULL CHECK (status IN ('OPEN', 'IN_PROGRESS', 'ON_HOLD', 'RESOLVED', 'CLOSED')),
    priority          VARCHAR(2)   NOT NULL CHECK (priority IN ('P1', 'P2', 'P3', 'P4')),
    category          VARCHAR(20)  NOT NULL CHECK (category IN ('NETWORK', 'HARDWARE', 'SOFTWARE', 'ACCESS', 'SECURITY', 'OTHER')),
    reporter_id       BIGINT       NOT NULL REFERENCES users (id),
    assignee_id       BIGINT       REFERENCES users (id),
    escalation_level  SMALLINT     NOT NULL DEFAULT 0 CHECK (escalation_level >= 0),
    response_due_at   TIMESTAMPTZ  NOT NULL,
    resolution_due_at TIMESTAMPTZ  NOT NULL,
    first_response_at TIMESTAMPTZ,
    resolved_at       TIMESTAMPTZ,
    closed_at         TIMESTAMPTZ,
    resolution_note   TEXT,
    sla_breached      BOOLEAN      NOT NULL DEFAULT FALSE,
    version           BIGINT       NOT NULL DEFAULT 0,   -- JPA optimistic locking
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT now()
);
-- Default list view (status filter + newest first) and per-person views.
CREATE INDEX ix_incidents_status_created   ON incidents (status, created_at DESC);
CREATE INDEX ix_incidents_created          ON incidents (created_at DESC);
CREATE INDEX ix_incidents_assignee_status  ON incidents (assignee_id, status);
CREATE INDEX ix_incidents_reporter_created ON incidents (reporter_id, created_at DESC);
-- SLA scanner only looks at active, not-yet-breached rows: keep that index tiny.
CREATE INDEX ix_incidents_sla_scan ON incidents (resolution_due_at)
    WHERE status IN ('OPEN', 'IN_PROGRESS', 'ON_HOLD') AND sla_breached = FALSE;
-- Substring search: the application queries lower(col) LIKE '%term%'; trigram GIN makes that indexable.
CREATE INDEX ix_incidents_title_trgm       ON incidents USING gin (lower(title) gin_trgm_ops);
CREATE INDEX ix_incidents_description_trgm ON incidents USING gin (lower(description) gin_trgm_ops);

CREATE TABLE incident_comments (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    incident_id BIGINT      NOT NULL REFERENCES incidents (id) ON DELETE CASCADE,
    author_id   BIGINT      NOT NULL REFERENCES users (id),
    body        TEXT        NOT NULL,
    internal    BOOLEAN     NOT NULL DEFAULT FALSE,     -- internal notes are hidden from requesters
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_comments_incident ON incident_comments (incident_id, created_at);

-- ---------------------------------------------------------------- audit log (append-only)
CREATE TABLE audit_events (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    actor_id    BIGINT      REFERENCES users (id),      -- NULL = system (e.g. SLA scheduler)
    action      VARCHAR(40) NOT NULL,
    entity_type VARCHAR(30) NOT NULL,
    entity_id   BIGINT      NOT NULL,
    details     JSONB       NOT NULL DEFAULT '{}'::jsonb,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_audit_entity  ON audit_events (entity_type, entity_id, created_at DESC);
CREATE INDEX ix_audit_created ON audit_events (created_at DESC);
CREATE INDEX ix_audit_actor   ON audit_events (actor_id, created_at DESC);

CREATE FUNCTION forbid_audit_mutation() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION 'audit_events is append-only';
END
$$ LANGUAGE plpgsql;

CREATE TRIGGER audit_events_append_only
    BEFORE UPDATE OR DELETE ON audit_events
    FOR EACH ROW EXECUTE FUNCTION forbid_audit_mutation();

-- ---------------------------------------------------------------- notifications
CREATE TABLE notifications (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id     BIGINT       NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    type        VARCHAR(30)  NOT NULL,
    message     VARCHAR(500) NOT NULL,
    incident_id BIGINT       REFERENCES incidents (id) ON DELETE CASCADE,
    read_at     TIMESTAMPTZ,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX ix_notifications_user        ON notifications (user_id, created_at DESC);
CREATE INDEX ix_notifications_user_unread ON notifications (user_id) WHERE read_at IS NULL;

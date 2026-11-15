-- Pipewise v2 core schema. Design notes: docs/architecture/
--
-- Conventions
--  * Every business table carries tenant_id, so one deployment can serve several companies and no
--    query can mix their data (enforced in the application by Hibernate's @TenantId).
--  * Columns are ordered widest-first (8-byte, 4-byte, 2-byte, 1-byte, then variable-length).
--    PostgreSQL aligns fixed-width values, so mixing sizes wastes padding bytes on every row.
--  * Values fixed by the code (roles, activity types, event types) are PostgreSQL ENUMs: 4 bytes on
--    disk whatever the label length, readable in SQL, and validated by the database. Values the
--    customer configures (pipeline stages, lead sources, lost reasons) are lookup tables with
--    integer keys.
--  * Money is stored as BIGINT minor units (paise / cents) plus a currency code: exact, compact and
--    fast, with no rounding.
--  * Business records are soft-deleted (deleted_at) so history and reports survive a delete.

CREATE EXTENSION IF NOT EXISTS pg_trgm;

CREATE TYPE user_role     AS ENUM ('ADMIN', 'MANAGER', 'REP');
CREATE TYPE stage_kind    AS ENUM ('OPEN', 'WON', 'LOST');
CREATE TYPE activity_type AS ENUM ('CALL', 'MEETING', 'EMAIL', 'NOTE');
CREATE TYPE entity_type   AS ENUM ('TENANT', 'USER', 'TEAM', 'ACCOUNT', 'CONTACT', 'DEAL', 'ACTIVITY', 'TASK', 'TARGET', 'IMPORT');
CREATE TYPE event_type    AS ENUM (
    'LOGIN_SUCCEEDED', 'LOGIN_FAILED', 'PASSWORD_CHANGED', 'SESSIONS_REVOKED',
    'USER_CREATED', 'USER_UPDATED', 'USER_DEACTIVATED', 'USER_REACTIVATED',
    'TEAM_CREATED', 'TEAM_UPDATED',
    'ACCOUNT_CREATED', 'ACCOUNT_UPDATED', 'ACCOUNT_DELETED', 'ACCOUNT_RESTORED', 'ACCOUNT_REASSIGNED',
    'CONTACT_CREATED', 'CONTACT_UPDATED', 'CONTACT_DELETED', 'CONTACT_RESTORED', 'CONTACT_REASSIGNED',
    'DEAL_CREATED', 'DEAL_UPDATED', 'DEAL_STAGE_CHANGED', 'DEAL_WON', 'DEAL_LOST', 'DEAL_REOPENED',
    'DEAL_DELETED', 'DEAL_RESTORED', 'DEAL_REASSIGNED',
    'ACTIVITY_LOGGED', 'ACTIVITY_UPDATED', 'ACTIVITY_DELETED',
    'TASK_CREATED', 'TASK_COMPLETED', 'TASK_REOPENED', 'TASK_UPDATED', 'TASK_DELETED',
    'TARGET_SET', 'RECORDS_IMPORTED', 'RECORDS_EXPORTED'
);

-- ---------------------------------------------------------------------------------------------
-- Tenancy and identity
-- ---------------------------------------------------------------------------------------------

CREATE TABLE tenants (
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    id         INT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    active     BOOLEAN     NOT NULL DEFAULT TRUE,
    currency   CHAR(3)     NOT NULL DEFAULT 'INR' CHECK (currency ~ '^[A-Z]{3}$'),
    slug       VARCHAR(40) NOT NULL UNIQUE CHECK (slug ~ '^[a-z0-9]([a-z0-9-]*[a-z0-9])?$'),
    name       VARCHAR(120) NOT NULL,
    -- IANA zone: decides where "today" and "this month" start on dashboards and in emails
    timezone   VARCHAR(64) NOT NULL DEFAULT 'Asia/Kolkata',
    locale     VARCHAR(16) NOT NULL DEFAULT 'en-IN'
);

CREATE TABLE teams (
    id         BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    manager_id BIGINT,
    created_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    tenant_id  INT          NOT NULL REFERENCES tenants (id),
    name       VARCHAR(80)  NOT NULL
);
CREATE UNIQUE INDEX uq_teams_name ON teams (tenant_id, lower(name));

CREATE TABLE users (
    id            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    team_id       BIGINT       REFERENCES teams (id) ON DELETE SET NULL,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    last_login_at TIMESTAMPTZ,
    tenant_id     INT          NOT NULL REFERENCES tenants (id),
    -- Copied into every access token; bumping it invalidates all of that user's tokens at once
    token_version INT          NOT NULL DEFAULT 0,
    version       INT          NOT NULL DEFAULT 0,
    role          user_role    NOT NULL,
    active        BOOLEAN      NOT NULL DEFAULT TRUE,
    email         VARCHAR(254) NOT NULL,
    name          VARCHAR(120) NOT NULL,
    password_hash VARCHAR(200) NOT NULL,
    phone         VARCHAR(32)
);
-- Users are never deleted (their history must stay attributable); they are deactivated instead
CREATE UNIQUE INDEX uq_users_email ON users (tenant_id, lower(email));
CREATE INDEX idx_users_team ON users (team_id) WHERE team_id IS NOT NULL;

ALTER TABLE teams ADD CONSTRAINT fk_teams_manager FOREIGN KEY (manager_id) REFERENCES users (id) ON DELETE SET NULL;

-- Long-lived login sessions. Only a SHA-256 hash is stored, so a database leak does not leak
-- usable tokens. Each refresh rotates the token; replaying a rotated token revokes the whole
-- family (the attacker and the real user are both logged out, and the user notices).
CREATE TABLE refresh_tokens (
    id           BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id      BIGINT      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at   TIMESTAMPTZ NOT NULL,
    revoked_at   TIMESTAMPTZ,
    family_id    UUID        NOT NULL,
    -- TRUE when revoked because it was exchanged for a newer token (not by logout or reuse detection)
    rotated      BOOLEAN     NOT NULL DEFAULT FALSE,
    token_hash   BYTEA       NOT NULL UNIQUE,
    created_ip   INET,
    user_agent   VARCHAR(200)
);
CREATE INDEX idx_refresh_tokens_user ON refresh_tokens (user_id) WHERE revoked_at IS NULL;
CREATE INDEX idx_refresh_tokens_family ON refresh_tokens (family_id);
CREATE INDEX idx_refresh_tokens_expiry ON refresh_tokens (expires_at);

-- ---------------------------------------------------------------------------------------------
-- Customer-configurable lookups
-- ---------------------------------------------------------------------------------------------

CREATE TABLE pipelines (
    id         INT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id  INT         NOT NULL REFERENCES tenants (id),
    is_default BOOLEAN     NOT NULL DEFAULT FALSE,
    name       VARCHAR(80) NOT NULL
);
CREATE UNIQUE INDEX uq_pipelines_default ON pipelines (tenant_id) WHERE is_default;

CREATE TABLE pipeline_stages (
    id          INT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id   INT        NOT NULL REFERENCES tenants (id),
    pipeline_id INT        NOT NULL REFERENCES pipelines (id),
    kind        stage_kind NOT NULL,
    position    SMALLINT   NOT NULL,
    -- Chance of winning at this stage, for the weighted pipeline forecast
    probability SMALLINT   NOT NULL CHECK (probability BETWEEN 0 AND 100),
    active      BOOLEAN    NOT NULL DEFAULT TRUE,
    name        VARCHAR(60) NOT NULL,
    CONSTRAINT uq_stage_position UNIQUE (pipeline_id, position) DEFERRABLE INITIALLY DEFERRED
);

CREATE TABLE lead_sources (
    id        INT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id INT         NOT NULL REFERENCES tenants (id),
    position  SMALLINT    NOT NULL DEFAULT 0,
    active    BOOLEAN     NOT NULL DEFAULT TRUE,
    name      VARCHAR(60) NOT NULL
);
CREATE UNIQUE INDEX uq_lead_sources_name ON lead_sources (tenant_id, lower(name));

CREATE TABLE lost_reasons (
    id        INT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id INT         NOT NULL REFERENCES tenants (id),
    position  SMALLINT    NOT NULL DEFAULT 0,
    active    BOOLEAN     NOT NULL DEFAULT TRUE,
    name      VARCHAR(80) NOT NULL
);
CREATE UNIQUE INDEX uq_lost_reasons_name ON lost_reasons (tenant_id, lower(name));

-- ---------------------------------------------------------------------------------------------
-- CRM records: an account (company) has contacts (people) and deals (opportunities). A deal can
-- also belong to a contact with no company, for customers who are individuals.
-- ---------------------------------------------------------------------------------------------

CREATE TABLE accounts (
    id             BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    owner_id       BIGINT       NOT NULL REFERENCES users (id),
    created_by     BIGINT       NOT NULL REFERENCES users (id),
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    deleted_at     TIMESTAMPTZ,
    -- Set when the first deal is won: from then on this account is a client
    customer_since TIMESTAMPTZ,
    tenant_id      INT          NOT NULL REFERENCES tenants (id),
    source_id      INT          REFERENCES lead_sources (id),
    version        INT          NOT NULL DEFAULT 0,
    country        CHAR(2),
    name           VARCHAR(200) NOT NULL,
    domain         VARCHAR(253),
    industry       VARCHAR(80),
    phone          VARCHAR(32),
    website        VARCHAR(300),
    city           VARCHAR(100),
    notes          TEXT
);
CREATE INDEX idx_accounts_owner ON accounts (tenant_id, owner_id) WHERE deleted_at IS NULL;
CREATE INDEX idx_accounts_updated ON accounts (tenant_id, updated_at DESC, id DESC) WHERE deleted_at IS NULL;
CREATE INDEX idx_accounts_name_trgm ON accounts USING gin (lower(name) gin_trgm_ops) WHERE deleted_at IS NULL;
CREATE UNIQUE INDEX uq_accounts_domain ON accounts (tenant_id, lower(domain)) WHERE domain IS NOT NULL AND deleted_at IS NULL;

CREATE TABLE contacts (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    account_id  BIGINT       REFERENCES accounts (id),
    owner_id    BIGINT       NOT NULL REFERENCES users (id),
    created_by  BIGINT       NOT NULL REFERENCES users (id),
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    deleted_at  TIMESTAMPTZ,
    tenant_id   INT          NOT NULL REFERENCES tenants (id),
    source_id   INT          REFERENCES lead_sources (id),
    version     INT          NOT NULL DEFAULT 0,
    first_name  VARCHAR(80)  NOT NULL,
    last_name   VARCHAR(80),
    email       VARCHAR(254),
    -- As typed by the user, for display
    phone       VARCHAR(32),
    -- Normalised (E.164, e.g. +919876543210), for duplicate detection and search
    phone_e164  VARCHAR(16),
    job_title   VARCHAR(120),
    notes       TEXT
);
CREATE INDEX idx_contacts_owner ON contacts (tenant_id, owner_id) WHERE deleted_at IS NULL;
CREATE INDEX idx_contacts_account ON contacts (account_id) WHERE deleted_at IS NULL;
CREATE INDEX idx_contacts_updated ON contacts (tenant_id, updated_at DESC, id DESC) WHERE deleted_at IS NULL;
CREATE UNIQUE INDEX uq_contacts_email ON contacts (tenant_id, lower(email)) WHERE email IS NOT NULL AND deleted_at IS NULL;
-- Not unique: colleagues often share an office number. Used to warn about likely duplicates.
CREATE INDEX idx_contacts_phone ON contacts (tenant_id, phone_e164) WHERE phone_e164 IS NOT NULL AND deleted_at IS NULL;
CREATE INDEX idx_contacts_name_trgm ON contacts
    USING gin (lower(first_name || ' ' || coalesce(last_name, '')) gin_trgm_ops) WHERE deleted_at IS NULL;

CREATE TABLE deals (
    id               BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    account_id       BIGINT       REFERENCES accounts (id),
    contact_id       BIGINT       REFERENCES contacts (id),
    owner_id         BIGINT       NOT NULL REFERENCES users (id),
    created_by       BIGINT       NOT NULL REFERENCES users (id),
    -- Who won it. Revenue stays credited to the closer even if the deal is reassigned later.
    closed_by        BIGINT       REFERENCES users (id),
    amount_minor     BIGINT       NOT NULL DEFAULT 0 CHECK (amount_minor >= 0),
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    stage_changed_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    closed_at        TIMESTAMPTZ,
    deleted_at       TIMESTAMPTZ,
    tenant_id        INT          NOT NULL REFERENCES tenants (id),
    stage_id         INT          NOT NULL REFERENCES pipeline_stages (id),
    source_id        INT          REFERENCES lead_sources (id),
    lost_reason_id   INT          REFERENCES lost_reasons (id),
    version          INT          NOT NULL DEFAULT 0,
    expected_close   DATE,
    currency         CHAR(3)      NOT NULL,
    title            VARCHAR(200) NOT NULL,
    lost_note        VARCHAR(500),
    CONSTRAINT ck_deal_party CHECK (account_id IS NOT NULL OR contact_id IS NOT NULL)
);
CREATE INDEX idx_deals_owner_stage ON deals (tenant_id, owner_id, stage_id) WHERE deleted_at IS NULL;
CREATE INDEX idx_deals_closed ON deals (tenant_id, closed_at) WHERE closed_at IS NOT NULL AND deleted_at IS NULL;
CREATE INDEX idx_deals_created ON deals (tenant_id, created_at) WHERE deleted_at IS NULL;
CREATE INDEX idx_deals_account ON deals (account_id) WHERE account_id IS NOT NULL;
CREATE INDEX idx_deals_contact ON deals (contact_id) WHERE contact_id IS NOT NULL;

-- Every stage move, for funnel conversion rates and "time spent in each stage" reports
CREATE TABLE deal_stage_changes (
    id            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    deal_id       BIGINT      NOT NULL REFERENCES deals (id),
    changed_by    BIGINT      NOT NULL REFERENCES users (id),
    changed_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    tenant_id     INT         NOT NULL REFERENCES tenants (id),
    from_stage_id INT         REFERENCES pipeline_stages (id),
    to_stage_id   INT         NOT NULL REFERENCES pipeline_stages (id)
);
CREATE INDEX idx_stage_changes_deal ON deal_stage_changes (deal_id, changed_at);
CREATE INDEX idx_stage_changes_time ON deal_stage_changes (tenant_id, changed_at);

CREATE TABLE activities (
    id           BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id      BIGINT        NOT NULL REFERENCES users (id),
    account_id   BIGINT        REFERENCES accounts (id),
    contact_id   BIGINT        REFERENCES contacts (id),
    deal_id      BIGINT        REFERENCES deals (id),
    occurred_at  TIMESTAMPTZ   NOT NULL,
    created_at   TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at   TIMESTAMPTZ   NOT NULL DEFAULT now(),
    deleted_at   TIMESTAMPTZ,
    tenant_id    INT           NOT NULL REFERENCES tenants (id),
    type         activity_type NOT NULL,
    duration_min SMALLINT      CHECK (duration_min >= 0),
    body         TEXT          NOT NULL,
    CONSTRAINT ck_activity_subject CHECK (account_id IS NOT NULL OR contact_id IS NOT NULL OR deal_id IS NOT NULL)
);
CREATE INDEX idx_activities_user_time ON activities (tenant_id, user_id, occurred_at DESC) WHERE deleted_at IS NULL;
CREATE INDEX idx_activities_account ON activities (account_id, occurred_at DESC) WHERE account_id IS NOT NULL;
CREATE INDEX idx_activities_contact ON activities (contact_id, occurred_at DESC) WHERE contact_id IS NOT NULL;
CREATE INDEX idx_activities_deal ON activities (deal_id, occurred_at DESC) WHERE deal_id IS NOT NULL;

-- Follow-ups and to-dos
CREATE TABLE tasks (
    id                  BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    assignee_id         BIGINT       NOT NULL REFERENCES users (id),
    created_by          BIGINT       NOT NULL REFERENCES users (id),
    account_id          BIGINT       REFERENCES accounts (id),
    contact_id          BIGINT       REFERENCES contacts (id),
    deal_id             BIGINT       REFERENCES deals (id),
    due_at              TIMESTAMPTZ  NOT NULL,
    completed_at        TIMESTAMPTZ,
    -- Set once the overdue alert has been queued, so each task is announced exactly once
    overdue_notified_at TIMESTAMPTZ,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    deleted_at          TIMESTAMPTZ,
    tenant_id           INT          NOT NULL REFERENCES tenants (id),
    version             INT          NOT NULL DEFAULT 0,
    title               VARCHAR(255) NOT NULL,
    notes               TEXT
);
CREATE INDEX idx_tasks_open ON tasks (tenant_id, assignee_id, due_at) WHERE completed_at IS NULL AND deleted_at IS NULL;
-- Tiny index the overdue job scans every minute: only open tasks not yet announced
CREATE INDEX idx_tasks_overdue_queue ON tasks (due_at)
    WHERE completed_at IS NULL AND overdue_notified_at IS NULL AND deleted_at IS NULL;
CREATE INDEX idx_tasks_deal ON tasks (deal_id) WHERE deal_id IS NOT NULL;
CREATE INDEX idx_tasks_account ON tasks (account_id) WHERE account_id IS NOT NULL;

CREATE TABLE monthly_targets (
    user_id       BIGINT  NOT NULL REFERENCES users (id),
    revenue_minor BIGINT  NOT NULL DEFAULT 0 CHECK (revenue_minor >= 0),
    tenant_id     INT     NOT NULL REFERENCES tenants (id),
    deals_won     INT     NOT NULL DEFAULT 0 CHECK (deals_won >= 0),
    month         DATE    NOT NULL CHECK (EXTRACT(DAY FROM month) = 1),
    PRIMARY KEY (user_id, month)
);

-- ---------------------------------------------------------------------------------------------
-- Event log: who did what, when. Powers the live feed, record timelines and the audit trail.
--
-- This is the table that grows fastest (every action writes a row), so it is partitioned by
-- month: queries for recent activity touch one small partition, and retention drops a whole old
-- partition instantly instead of running a huge DELETE. Rows hold codes and ids plus a small
-- JSONB payload (for updates: the changed fields' old and new values); display text is built when
-- read, so it is never stale and takes no space.
-- ---------------------------------------------------------------------------------------------

CREATE TABLE events (
    id          BIGINT GENERATED ALWAYS AS IDENTITY,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    actor_id    BIGINT      REFERENCES users (id),
    entity_id   BIGINT,
    tenant_id   INT         NOT NULL REFERENCES tenants (id),
    type        event_type  NOT NULL,
    entity_type entity_type,
    payload     JSONB,
    PRIMARY KEY (created_at, id)
) PARTITION BY RANGE (created_at);

CREATE INDEX idx_events_feed ON events (tenant_id, created_at DESC, id DESC);
CREATE INDEX idx_events_actor ON events (tenant_id, actor_id, created_at DESC);
CREATE INDEX idx_events_entity ON events (entity_type, entity_id, created_at DESC);

-- Rows outside every monthly partition land here instead of failing the insert
CREATE TABLE events_default PARTITION OF events DEFAULT;

-- Creates monthly partitions from the current month to months_ahead months ahead. Idempotent and
-- safe to run concurrently from several app instances (an advisory lock serialises them).
CREATE FUNCTION ensure_event_partitions(months_ahead INT) RETURNS INT
LANGUAGE plpgsql AS $$
DECLARE
    month_start DATE;
    created     INT := 0;
    part_name   TEXT;
BEGIN
    PERFORM pg_advisory_xact_lock(hashtext('ensure_event_partitions'));
    FOR i IN 0..months_ahead LOOP
        month_start := (date_trunc('month', now() AT TIME ZONE 'UTC') + make_interval(months => i))::date;
        part_name := 'events_' || to_char(month_start, 'YYYY_MM');
        IF to_regclass(part_name) IS NULL THEN
            EXECUTE format('CREATE TABLE %I PARTITION OF events FOR VALUES FROM (%L) TO (%L)',
                           part_name,
                           month_start::timestamp AT TIME ZONE 'UTC',
                           (month_start + INTERVAL '1 month')::timestamp AT TIME ZONE 'UTC');
            created := created + 1;
        END IF;
    END LOOP;
    RETURN created;
END;
$$;

-- Drops monthly partitions that ended more than keep_months months ago; returns how many
CREATE FUNCTION drop_old_event_partitions(keep_months INT) RETURNS INT
LANGUAGE plpgsql AS $$
DECLARE
    cutoff  DATE := (date_trunc('month', now() AT TIME ZONE 'UTC') - make_interval(months => keep_months))::date;
    part    RECORD;
    dropped INT := 0;
BEGIN
    PERFORM pg_advisory_xact_lock(hashtext('ensure_event_partitions'));
    FOR part IN
        SELECT c.relname
        FROM pg_inherits i
        JOIN pg_class c ON c.oid = i.inhrelid
        WHERE i.inhparent = 'events'::regclass AND c.relname ~ '^events_\d{4}_\d{2}$'
    LOOP
        IF to_date(substring(part.relname FROM 8), 'YYYY_MM') < cutoff THEN
            EXECUTE format('DROP TABLE %I', part.relname);
            dropped := dropped + 1;
        END IF;
    END LOOP;
    RETURN dropped;
END;
$$;

SELECT ensure_event_partitions(2);

-- Phase 5: new-lead alerts, SLA timers and outgoing webhooks. All three are driven by the events
-- the app already records, inside the same transaction as the change that causes them.

ALTER TYPE event_type ADD VALUE 'SLA_BREACHED';

-- ---------------------------------------------------------------------------------------------
-- New-lead alerts: admins (and the owner's team manager) are told about every new deal.
-- New rows are pending by default; rows that existed before this migration are not, so turning
-- the feature on does not announce the whole history. The worker clears the flag in the same
-- transaction that queues the email, and groups everything pending into one email per person.
-- ---------------------------------------------------------------------------------------------
ALTER TABLE tenants ADD COLUMN new_lead_alerts BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE users ADD COLUMN email_new_leads BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE deals ADD COLUMN lead_alert_pending BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE deals ALTER COLUMN lead_alert_pending SET DEFAULT TRUE;
CREATE INDEX idx_deals_lead_alert_queue ON deals (tenant_id) WHERE lead_alert_pending;

-- ---------------------------------------------------------------------------------------------
-- SLA: time limits per pipeline stage, counted in working hours.
--   RESPONSE   - after a deal enters the stage, someone must log a call, meeting, email or note on it
--   STAGE_TIME - the deal must leave the stage
-- Each deal entering a stage gets one timer per active policy of that stage. Deadlines are worked
-- out once, when the timer starts, so later changes to working hours do not move them.
-- ---------------------------------------------------------------------------------------------
CREATE TYPE sla_kind AS ENUM ('RESPONSE', 'STAGE_TIME');
CREATE TYPE sla_outcome AS ENUM ('MET', 'MISSED', 'CANCELLED');

CREATE TABLE sla_policies (
    id             INT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id      INT         NOT NULL REFERENCES tenants (id),
    stage_id       INT         NOT NULL REFERENCES pipeline_stages (id),
    created_by     BIGINT      REFERENCES users (id),
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    target_minutes INT         NOT NULL CHECK (target_minutes BETWEEN 1 AND 525600),
    -- A warning goes to the owner when this share of the time has passed (0 = no warning)
    warn_percent   SMALLINT    NOT NULL DEFAULT 80 CHECK (warn_percent BETWEEN 0 AND 99),
    kind           sla_kind    NOT NULL,
    active         BOOLEAN     NOT NULL DEFAULT TRUE
);
CREATE UNIQUE INDEX uq_sla_policy ON sla_policies (tenant_id, stage_id, kind);

CREATE TABLE sla_timers (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id   INT          NOT NULL REFERENCES tenants (id),
    deal_id     BIGINT       NOT NULL REFERENCES deals (id),
    policy_id   INT          NOT NULL REFERENCES sla_policies (id) ON DELETE CASCADE,
    -- Whose clock it is: the owner when the timer started (reassignment moves running timers)
    owner_id    BIGINT       NOT NULL REFERENCES users (id),
    started_at  TIMESTAMPTZ  NOT NULL,
    warn_at     TIMESTAMPTZ,
    due_at      TIMESTAMPTZ  NOT NULL,
    warned_at   TIMESTAMPTZ,
    breached_at TIMESTAMPTZ,
    ended_at    TIMESTAMPTZ,
    outcome     sla_outcome,
    CONSTRAINT ck_sla_timer_end CHECK ((ended_at IS NULL) = (outcome IS NULL))
);
-- At most one running timer per deal and policy
CREATE UNIQUE INDEX uq_sla_timer_running ON sla_timers (deal_id, policy_id) WHERE ended_at IS NULL;
-- What the monitor scans every minute: only running timers
CREATE INDEX idx_sla_timers_running ON sla_timers (due_at) WHERE ended_at IS NULL;
CREATE INDEX idx_sla_timers_report ON sla_timers (tenant_id, ended_at) WHERE ended_at IS NOT NULL;

-- ---------------------------------------------------------------------------------------------
-- Webhooks: other systems (e.g. the revenue system) are told about deal changes over HTTPS.
-- Deliveries are an outbox like email_outbox: written with the change, sent by a worker, retried
-- for about a day. Each is signed with the endpoint's secret (HMAC-SHA256), which therefore has
-- to be stored readable; only admins can see it, and only when it is created or rotated.
-- ---------------------------------------------------------------------------------------------
CREATE TYPE webhook_status AS ENUM ('PENDING', 'SENT', 'FAILED');

CREATE TABLE webhook_endpoints (
    id                   BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id            INT          NOT NULL REFERENCES tenants (id),
    created_by           BIGINT       REFERENCES users (id),
    created_at           TIMESTAMPTZ  NOT NULL DEFAULT now(),
    last_success_at      TIMESTAMPTZ,
    -- Deliveries given up on in a row; at the limit the endpoint is switched off and admins told
    consecutive_failures INT          NOT NULL DEFAULT 0,
    active               BOOLEAN      NOT NULL DEFAULT TRUE,
    event_types          TEXT[]       NOT NULL,
    url                  VARCHAR(500) NOT NULL,
    secret               VARCHAR(100) NOT NULL,
    description          VARCHAR(200),
    disabled_reason      VARCHAR(300)
);
CREATE INDEX idx_webhook_endpoints_tenant ON webhook_endpoints (tenant_id) WHERE active;

CREATE TABLE webhook_deliveries (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    endpoint_id     BIGINT         NOT NULL REFERENCES webhook_endpoints (id) ON DELETE CASCADE,
    -- The event it reports; the receiver uses it to ignore a repeated delivery
    event_id        BIGINT,
    created_at      TIMESTAMPTZ    NOT NULL DEFAULT now(),
    next_attempt_at TIMESTAMPTZ    NOT NULL DEFAULT now(),
    delivered_at    TIMESTAMPTZ,
    tenant_id       INT            NOT NULL REFERENCES tenants (id),
    attempts        SMALLINT       NOT NULL DEFAULT 0,
    response_code   SMALLINT,
    duration_ms     INT,
    status          webhook_status NOT NULL DEFAULT 'PENDING',
    event_type      VARCHAR(60)    NOT NULL,
    payload         TEXT           NOT NULL,
    last_error      VARCHAR(500)
);
CREATE UNIQUE INDEX uq_webhook_delivery_event ON webhook_deliveries (endpoint_id, event_id) WHERE event_id IS NOT NULL;
CREATE INDEX idx_webhook_deliveries_queue ON webhook_deliveries (next_attempt_at) WHERE status = 'PENDING';
CREATE INDEX idx_webhook_deliveries_endpoint ON webhook_deliveries (endpoint_id, created_at DESC);

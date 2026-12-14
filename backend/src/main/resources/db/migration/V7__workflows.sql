-- Phase 5b: workflows. Admins write rules: "when <trigger>, if <conditions>, then <actions>".
--
-- Rules are data (JSONB), not code: adding a rule needs no deployment. Runs go through an outbox
-- like emails and webhooks: when an event matches a rule, a run is queued in the same transaction,
-- and a worker carries out its actions afterwards, each run in one transaction (all its actions
-- happen, or none do and it is retried).

CREATE TYPE workflow_trigger AS ENUM ('DEAL_CREATED', 'DEAL_STAGE_CHANGED', 'DEAL_WON', 'DEAL_LOST', 'DEAL_IDLE', 'SLA_BREACHED');
CREATE TYPE workflow_run_status AS ENUM ('PENDING', 'SUCCEEDED', 'FAILED');

CREATE TABLE workflows (
    id                   INT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id            INT              NOT NULL REFERENCES tenants (id),
    -- Things the rule creates (tasks, notes) are recorded as made on behalf of this admin
    created_by           BIGINT           NOT NULL REFERENCES users (id),
    created_at           TIMESTAMPTZ      NOT NULL DEFAULT now(),
    updated_at           TIMESTAMPTZ      NOT NULL DEFAULT now(),
    last_run_at          TIMESTAMPTZ,
    trigger              workflow_trigger NOT NULL,
    -- DEAL_IDLE only: days without any activity or stage move
    idle_days            SMALLINT         CHECK (idle_days BETWEEN 1 AND 365),
    active               BOOLEAN          NOT NULL DEFAULT TRUE,
    -- Next person in a round-robin assignment
    round_robin          INT              NOT NULL DEFAULT 0,
    -- Runs given up on in a row; at the limit the rule is paused and admins told
    consecutive_failures INT              NOT NULL DEFAULT 0,
    -- Runs skipped because the rule hit its hourly limit (a burst, e.g. a big import)
    throttled            INT              NOT NULL DEFAULT 0,
    name                 VARCHAR(120)     NOT NULL,
    description          VARCHAR(500),
    paused_reason        VARCHAR(300),
    conditions           JSONB            NOT NULL DEFAULT '[]',
    actions              JSONB            NOT NULL,
    CONSTRAINT ck_workflow_idle CHECK ((trigger = 'DEAL_IDLE') = (idle_days IS NOT NULL))
);
-- Looked up on every deal event: only the active rules of one company and one trigger
CREATE INDEX idx_workflows_trigger ON workflows (tenant_id, trigger) WHERE active;

CREATE TABLE workflow_runs (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    workflow_id     INT                 NOT NULL REFERENCES workflows (id) ON DELETE CASCADE,
    tenant_id       INT                 NOT NULL REFERENCES tenants (id),
    deal_id         BIGINT              NOT NULL REFERENCES deals (id),
    event_id        BIGINT,
    created_at      TIMESTAMPTZ         NOT NULL DEFAULT now(),
    next_attempt_at TIMESTAMPTZ         NOT NULL DEFAULT now(),
    finished_at     TIMESTAMPTZ,
    attempts        SMALLINT            NOT NULL DEFAULT 0,
    status          workflow_run_status NOT NULL DEFAULT 'PENDING',
    -- One run per rule per event ("event:123"), or per idle stretch of a deal ("idle:45:1795000000")
    dedupe_key      VARCHAR(100)        NOT NULL,
    -- What the deal looked like when the rule matched (shown in the run log)
    context         JSONB               NOT NULL,
    -- What the actions did, one line each
    result          JSONB,
    error           VARCHAR(500)
);
CREATE UNIQUE INDEX uq_workflow_run ON workflow_runs (workflow_id, dedupe_key);
CREATE INDEX idx_workflow_runs_queue ON workflow_runs (next_attempt_at) WHERE status = 'PENDING';
CREATE INDEX idx_workflow_runs_log ON workflow_runs (workflow_id, created_at DESC);

-- Notes a rule writes on a deal's timeline. They do not count as someone working the deal: they
-- neither meet a response SLA nor reset the "no activity for N days" clock.
ALTER TABLE activities ADD COLUMN workflow_id INT REFERENCES workflows (id) ON DELETE SET NULL;

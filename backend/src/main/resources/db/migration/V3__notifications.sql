-- Phase 3: overdue follow-up emails through a transactional outbox, and the event the live feed shows.

-- A follow-up passed its due time without being completed (system event: no actor)
ALTER TYPE event_type ADD VALUE 'TASK_OVERDUE';

CREATE TYPE email_status AS ENUM ('PENDING', 'SENT', 'FAILED');

-- Emails are not sent from inside business transactions. They are written here in the same
-- transaction as the change that causes them, and a worker delivers them afterwards:
--  * an email exists only if the change committed (no "email sent, then rolled back");
--  * if the mail server is down, nothing is lost: delivery is retried with growing delays;
--  * dedupe_key makes a repeated job run harmless (no duplicate email for the same overdue task).
CREATE TABLE email_outbox (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id         BIGINT       REFERENCES users (id),
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    -- When the worker may (re)try next; also a lease while a worker is sending it
    next_attempt_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    sent_at         TIMESTAMPTZ,
    tenant_id       INT          NOT NULL REFERENCES tenants (id),
    attempts        SMALLINT     NOT NULL DEFAULT 0,
    status          email_status NOT NULL DEFAULT 'PENDING',
    dedupe_key      VARCHAR(100) NOT NULL,
    to_email        VARCHAR(254) NOT NULL,
    subject         VARCHAR(200) NOT NULL,
    body            TEXT         NOT NULL,
    last_error      VARCHAR(500)
);
CREATE UNIQUE INDEX uq_email_outbox_dedupe ON email_outbox (tenant_id, dedupe_key);
-- The worker's queue: only undelivered rows, so it stays tiny however many emails were ever sent
CREATE INDEX idx_email_outbox_queue ON email_outbox (next_attempt_at) WHERE status = 'PENDING';
CREATE INDEX idx_email_outbox_sent ON email_outbox (sent_at) WHERE status = 'SENT';

-- Dashboard: deals each user created in a period
CREATE INDEX idx_deals_creator ON deals (tenant_id, created_by, created_at) WHERE deleted_at IS NULL;

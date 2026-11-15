-- Where each lead came from, for the "which source brings the best leads" report
ALTER TABLE clients ADD COLUMN source VARCHAR(20) NOT NULL DEFAULT 'OTHER'
    CHECK (source IN ('WEBSITE', 'REFERRAL', 'WALK_IN', 'COLD_CALL', 'SOCIAL_MEDIA', 'EVENT', 'ADVERTISEMENT', 'OTHER'));
CREATE INDEX idx_clients_created ON clients (created_at);

-- One row per marketing person per month; month is always the first day of the month
CREATE TABLE monthly_targets (
    id                 BIGSERIAL PRIMARY KEY,
    user_id            BIGINT         NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    month              DATE           NOT NULL CHECK (EXTRACT(DAY FROM month) = 1),
    revenue_target     NUMERIC(14, 2) NOT NULL DEFAULT 0 CHECK (revenue_target >= 0),
    conversions_target INT            NOT NULL DEFAULT 0 CHECK (conversions_target >= 0),
    UNIQUE (user_id, month)
);

CREATE TABLE notifications (
    id         BIGSERIAL PRIMARY KEY,
    user_id    BIGINT       NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    type       VARCHAR(30)  NOT NULL,
    title      VARCHAR(200) NOT NULL,
    body       VARCHAR(500),
    link       VARCHAR(200),
    read_at    TIMESTAMPTZ,
    created_at TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_notifications_user ON notifications (user_id, created_at DESC);
CREATE INDEX idx_notifications_unread ON notifications (user_id) WHERE read_at IS NULL;

-- Each overdue follow-up is announced once
ALTER TABLE follow_ups ADD COLUMN overdue_notified BOOLEAN NOT NULL DEFAULT FALSE;
-- Don't flood people with notifications for follow-ups that were already overdue before this feature existed
UPDATE follow_ups SET overdue_notified = TRUE WHERE done = FALSE AND due_at < now();

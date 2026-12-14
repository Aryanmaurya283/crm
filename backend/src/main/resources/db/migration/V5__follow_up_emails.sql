-- Follow-up email rules: "due soon" notice, overdue alert, hourly reminders, escalation to the manager,
-- all sent only within the company's working hours and combined into one email per person.

-- Working hours, in the company's time zone. Minutes since midnight keep it to two small numbers;
-- days are a bit mask, Monday = 1, Tuesday = 2, Wednesday = 4 ... Sunday = 64 (default Monday to Saturday).
ALTER TABLE tenants
    ADD COLUMN workday_start_minute SMALLINT NOT NULL DEFAULT 540  CHECK (workday_start_minute BETWEEN 0 AND 1439),
    ADD COLUMN workday_end_minute   SMALLINT NOT NULL DEFAULT 1140 CHECK (workday_end_minute BETWEEN 1 AND 1440),
    ADD COLUMN work_days            SMALLINT NOT NULL DEFAULT 63   CHECK (work_days BETWEEN 1 AND 127),
    ADD CONSTRAINT ck_tenants_workday CHECK (workday_end_minute > workday_start_minute);

-- What each person wants by email. The overdue alert itself and escalations cannot be turned off.
ALTER TABLE users
    ADD COLUMN email_due_soon  BOOLEAN NOT NULL DEFAULT TRUE,
    ADD COLUMN email_reminders BOOLEAN NOT NULL DEFAULT TRUE;

ALTER TABLE tasks
    -- Set once the "due soon" notice has been considered, so it is never repeated for the same deadline
    ADD COLUMN due_soon_notified_at TIMESTAMPTZ,
    -- When the next email about this follow-up is due; NULL when none is planned. Emails held outside
    -- working hours simply wait here, so the morning email carries everything held overnight.
    ADD COLUMN next_email_at        TIMESTAMPTZ,
    -- Overdue emails sent for the current deadline: 1 = the alert, 2 and on = reminders
    ADD COLUMN emails_sent          SMALLINT NOT NULL DEFAULT 0;

-- The email job's queue: only follow-ups actually waiting for an email, so it stays tiny
CREATE INDEX idx_tasks_email_queue ON tasks (next_email_at)
    WHERE next_email_at IS NOT NULL AND completed_at IS NULL AND deleted_at IS NULL;

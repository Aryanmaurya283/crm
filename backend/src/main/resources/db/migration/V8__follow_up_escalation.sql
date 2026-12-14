-- When the overdue email about a follow-up actually went out (it waits for working hours, so this can be
-- well after the due time). The manager is told a fixed time after this, not after the due time, so a
-- follow-up that fell due overnight does not reach the manager minutes after its owner first hears of it.
ALTER TABLE tasks ADD COLUMN alerted_at TIMESTAMPTZ;

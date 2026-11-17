-- Phase 2: indexes and event types for the core CRM API (accounts, contacts, deals, activities, tasks).

-- A rep leaves or changes territory: all their records move to someone else in one step
ALTER TYPE event_type ADD VALUE 'RECORDS_HANDED_OVER';
-- An admin changed pipeline stages, lead sources or lost reasons
ALTER TYPE event_type ADD VALUE 'SETTINGS_UPDATED';

-- Deal search by title, and the default deal list order (most recently changed first)
CREATE INDEX idx_deals_title_trgm ON deals USING gin (lower(title) gin_trgm_ops) WHERE deleted_at IS NULL;
CREATE INDEX idx_deals_updated ON deals (tenant_id, updated_at DESC, id DESC) WHERE deleted_at IS NULL;

-- Completed follow-ups, newest first ("what did I finish this week")
CREATE INDEX idx_tasks_done ON tasks (tenant_id, assignee_id, completed_at DESC) WHERE completed_at IS NOT NULL AND deleted_at IS NULL;
CREATE INDEX idx_tasks_contact ON tasks (contact_id) WHERE contact_id IS NOT NULL;

-- A won deal is the only kind with a closer; reports and "is this account a client" rely on it
ALTER TABLE deals ADD CONSTRAINT ck_deal_closed CHECK (closed_by IS NULL OR closed_at IS NOT NULL);
-- A lost reason only makes sense on a closed deal
ALTER TABLE deals ADD CONSTRAINT ck_deal_lost_reason CHECK (lost_reason_id IS NULL OR closed_at IS NOT NULL);

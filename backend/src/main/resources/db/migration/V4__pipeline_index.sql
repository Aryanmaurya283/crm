-- Open pipeline per owner (dashboard). Covers the columns the query needs, so it is answered from
-- the index alone; only open deals are indexed, so it stays small as closed history grows.
CREATE INDEX idx_deals_open_pipeline ON deals (tenant_id, owner_id) INCLUDE (stage_id, amount_minor)
    WHERE closed_at IS NULL AND deleted_at IS NULL;

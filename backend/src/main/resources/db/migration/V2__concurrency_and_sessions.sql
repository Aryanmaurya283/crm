-- Optimistic locking: every update bumps the version, and a save based on a stale copy is rejected
-- instead of silently overwriting someone else's change.
ALTER TABLE clients ADD COLUMN version BIGINT NOT NULL DEFAULT 0;

-- Copied into every login token; bumping it (e.g. on password change) invalidates all earlier tokens.
ALTER TABLE users ADD COLUMN token_version INT NOT NULL DEFAULT 0;

-- Reporting queries filter clients by conversion month and events by actor and time
CREATE INDEX idx_clients_converted ON clients (converted_at) WHERE stage = 'CLIENT';

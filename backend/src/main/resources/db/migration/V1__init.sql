CREATE TABLE users (
    id            BIGSERIAL PRIMARY KEY,
    name          VARCHAR(120) NOT NULL,
    email         VARCHAR(160) NOT NULL UNIQUE,
    password_hash VARCHAR(100) NOT NULL,
    role          VARCHAR(20)  NOT NULL CHECK (role IN ('ADMIN', 'MARKETING')),
    phone         VARCHAR(40),
    active        BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE TABLE clients (
    id             BIGSERIAL PRIMARY KEY,
    name           VARCHAR(160) NOT NULL,
    company        VARCHAR(160),
    email          VARCHAR(160),
    phone          VARCHAR(40),
    notes          TEXT,
    stage          VARCHAR(20)  NOT NULL CHECK (stage IN ('LEAD', 'PROSPECT', 'CLIENT')),
    expected_value NUMERIC(14, 2) NOT NULL DEFAULT 0,
    closed_value   NUMERIC(14, 2),
    owner_id       BIGINT       NOT NULL REFERENCES users (id),
    converted_at   TIMESTAMPTZ,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_clients_owner ON clients (owner_id);
CREATE INDEX idx_clients_stage ON clients (stage);

CREATE TABLE activities (
    id          BIGSERIAL PRIMARY KEY,
    client_id   BIGINT      NOT NULL REFERENCES clients (id) ON DELETE CASCADE,
    user_id     BIGINT      NOT NULL REFERENCES users (id),
    type        VARCHAR(20) NOT NULL CHECK (type IN ('CALL', 'MEETING', 'EMAIL', 'NOTE')),
    description TEXT        NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_activities_client ON activities (client_id);
CREATE INDEX idx_activities_user_time ON activities (user_id, occurred_at);

CREATE TABLE follow_ups (
    id           BIGSERIAL PRIMARY KEY,
    client_id    BIGINT       NOT NULL REFERENCES clients (id) ON DELETE CASCADE,
    user_id      BIGINT       NOT NULL REFERENCES users (id),
    title        VARCHAR(255) NOT NULL,
    due_at       TIMESTAMPTZ  NOT NULL,
    done         BOOLEAN      NOT NULL DEFAULT FALSE,
    completed_at TIMESTAMPTZ,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_follow_ups_user_open ON follow_ups (user_id, done, due_at);
CREATE INDEX idx_follow_ups_client ON follow_ups (client_id);

-- Append-only log of everything a user does; powers the admin live feed and client timelines.
-- client_name is denormalised so the feed still reads correctly after a client is deleted.
CREATE TABLE events (
    id          BIGSERIAL PRIMARY KEY,
    actor_id    BIGINT       NOT NULL REFERENCES users (id),
    client_id   BIGINT       REFERENCES clients (id) ON DELETE SET NULL,
    client_name VARCHAR(160),
    type        VARCHAR(40)  NOT NULL,
    message     VARCHAR(500) NOT NULL,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_events_created ON events (created_at DESC);
CREATE INDEX idx_events_actor ON events (actor_id, created_at DESC);
CREATE INDEX idx_events_client ON events (client_id, created_at DESC);

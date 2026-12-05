-- SPDX-License-Identifier: AGPL-3.0-or-later
-- AnvilFit initial schema.

CREATE TABLE users (
    id            UUID PRIMARY KEY,
    email         TEXT NOT NULL,
    display_name  TEXT NOT NULL,
    password_hash TEXT NOT NULL,
    is_admin      BOOLEAN NOT NULL DEFAULT FALSE,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX users_email_idx ON users (lower(email));

-- Bearer tokens. Only a SHA-256 hash of the token is stored.
CREATE TABLE api_tokens (
    token_hash  BYTEA PRIMARY KEY,
    user_id     UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    label       TEXT NOT NULL,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at  TIMESTAMPTZ NOT NULL,
    last_used   TIMESTAMPTZ
);
CREATE INDEX api_tokens_user_idx ON api_tokens (user_id);

-- Every write gets the next value; the per-user change feed is "rows with seq > cursor".
CREATE SEQUENCE record_seq;

-- All synced health records. Type-specific fields live in payload (JSON); the columns are the
-- ones needed for sync, de-duplication and time-range queries.
CREATE TABLE records (
    id                UUID PRIMARY KEY,
    user_id           UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    kind              TEXT NOT NULL,
    origin            TEXT NOT NULL,
    hc_record_id      TEXT,
    client_record_id  TEXT,
    start_time        TIMESTAMPTZ NOT NULL,
    end_time          TIMESTAMPTZ,
    payload           JSONB NOT NULL,
    deleted           BOOLEAN NOT NULL DEFAULT FALSE,
    version           BIGINT NOT NULL,
    seq               BIGINT NOT NULL DEFAULT nextval('record_seq'),
    updated_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by        TEXT NOT NULL
);
-- Health Connect imports are idempotent on (origin, HC record id).
CREATE UNIQUE INDEX records_hc_idx ON records (user_id, origin, hc_record_id) WHERE hc_record_id IS NOT NULL;
CREATE INDEX records_feed_idx ON records (user_id, seq);
CREATE INDEX records_time_idx ON records (user_id, kind, start_time);

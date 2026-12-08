-- Scheduling: coaches publish sessions (a class, or an open one-to-one slot); their members book them.
CREATE TABLE bookable_sessions (
    id          UUID PRIMARY KEY,
    coach_id    UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    title       TEXT NOT NULL,
    description TEXT NOT NULL DEFAULT '',
    location    TEXT NOT NULL DEFAULT '',
    starts_at   TIMESTAMPTZ NOT NULL,
    ends_at     TIMESTAMPTZ NOT NULL CHECK (ends_at > starts_at),
    capacity    INT NOT NULL CHECK (capacity BETWEEN 1 AND 500),
    -- Only for this group's members (null: all the coach's members).
    group_id    UUID REFERENCES member_groups (id) ON DELETE CASCADE,
    cancelled   BOOLEAN NOT NULL DEFAULT FALSE,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX bookable_sessions_coach_idx ON bookable_sessions (coach_id, starts_at);

CREATE TABLE bookings (
    session_id UUID NOT NULL REFERENCES bookable_sessions (id) ON DELETE CASCADE,
    member_id  UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (session_id, member_id)
);
CREATE INDEX bookings_member_idx ON bookings (member_id);

-- A private calendar feed URL per person (only the hash of its secret is kept).
CREATE TABLE calendar_feeds (
    user_id    UUID PRIMARY KEY REFERENCES users (id) ON DELETE CASCADE,
    token_hash TEXT NOT NULL UNIQUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

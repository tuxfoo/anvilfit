-- The bell: things that happened to entries someone may see. Repeated events are grouped while unread
-- (group_key), e.g. "Sam logged 4 foods today" is one row with count 4.
CREATE TABLE notifications (
    id          UUID PRIMARY KEY,
    user_id     UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    type        TEXT NOT NULL,
    member_id   UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    actor_id    UUID REFERENCES users (id) ON DELETE SET NULL,
    record_kind TEXT,
    record_id   UUID,
    start_time  TIMESTAMPTZ,
    count       INT NOT NULL DEFAULT 1,
    group_key   TEXT NOT NULL,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    read_at     TIMESTAMPTZ
);
CREATE UNIQUE INDEX notifications_unread_group_idx ON notifications (user_id, group_key) WHERE read_at IS NULL;
CREATE INDEX notifications_user_idx ON notifications (user_id, updated_at DESC);

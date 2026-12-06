-- Direct messages between a coach and a member: one conversation per pair. Messages are rows in
-- comments (record_id = conversation id, member_id = the member).
CREATE TABLE conversations (
    id         UUID PRIMARY KEY,
    coach_id   UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    member_id  UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (coach_id, member_id)
);

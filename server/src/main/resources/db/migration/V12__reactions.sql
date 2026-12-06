-- Quick reactions (a small fixed set of emoji) on a member's entries, task days and comments.
CREATE TABLE reactions (
    target_id  UUID NOT NULL,
    member_id  UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    user_id    UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    emoji      TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (target_id, user_id, emoji)
);
CREATE INDEX reactions_member_idx ON reactions (member_id, target_id);

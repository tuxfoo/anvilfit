-- Announcements from a coach to a group. Members reply privately (messages), so they never see
-- each other's replies.
CREATE TABLE group_posts (
    id         UUID PRIMARY KEY,
    group_id   UUID NOT NULL REFERENCES member_groups (id) ON DELETE CASCADE,
    author_id  UUID REFERENCES users (id) ON DELETE SET NULL,
    body       TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    deleted    BOOLEAN NOT NULL DEFAULT FALSE
);
CREATE INDEX group_posts_group_idx ON group_posts (group_id, created_at DESC) WHERE NOT deleted;

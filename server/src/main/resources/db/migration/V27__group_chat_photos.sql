-- Pictures on tasks and announcements (media ids of the author's photos, like comments).
ALTER TABLE tasks ADD COLUMN photos JSONB NOT NULL DEFAULT '[]';
ALTER TABLE group_posts ADD COLUMN photos JSONB NOT NULL DEFAULT '[]';

-- Group chat: a coach turns it on for a group; its members and the coach post, comment and react.
ALTER TABLE member_groups ADD COLUMN chat_enabled BOOLEAN NOT NULL DEFAULT FALSE;

-- Posts (parent_id NULL) and comments on them (parent_id = the post). Deleting an account deletes
-- what it wrote, as the account deletion page promises.
CREATE TABLE group_chat (
    id         UUID PRIMARY KEY,
    group_id   UUID NOT NULL REFERENCES member_groups (id) ON DELETE CASCADE,
    parent_id  UUID REFERENCES group_chat (id) ON DELETE CASCADE,
    author_id  UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    body       TEXT NOT NULL,
    photos     JSONB NOT NULL DEFAULT '[]',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    edited_at  TIMESTAMPTZ,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE
);
CREATE INDEX group_chat_posts_idx ON group_chat (group_id, created_at DESC) WHERE parent_id IS NULL AND NOT deleted;
CREATE INDEX group_chat_comments_idx ON group_chat (parent_id, created_at) WHERE parent_id IS NOT NULL;

CREATE TABLE group_chat_reactions (
    message_id UUID NOT NULL REFERENCES group_chat (id) ON DELETE CASCADE,
    user_id    UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    emoji      TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (message_id, user_id, emoji)
);

-- When each person last opened each group's chat, for unread counts.
CREATE TABLE group_chat_reads (
    group_id UUID NOT NULL REFERENCES member_groups (id) ON DELETE CASCADE,
    user_id  UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    read_at  TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (group_id, user_id)
);

-- Comment threads on a member's entries (workouts, food), between the member and their coaches.
CREATE TABLE comments (
    id         UUID PRIMARY KEY,
    member_id  UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    record_id  UUID NOT NULL,
    author_id  UUID REFERENCES users (id) ON DELETE SET NULL,
    body       TEXT NOT NULL,
    photos     JSONB NOT NULL DEFAULT '[]',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    edited_at  TIMESTAMPTZ,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE
);
CREATE INDEX comments_thread_idx ON comments (member_id, record_id, created_at);

-- When each person last read each thread, for unread counts.
CREATE TABLE comment_reads (
    user_id   UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    record_id UUID NOT NULL,
    read_at   TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (user_id, record_id)
);

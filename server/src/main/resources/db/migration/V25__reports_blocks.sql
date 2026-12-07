-- Blocking and reporting, for what people write to each other (comments, messages, announcements).

-- blocker no longer sees blocked's comments, messages or announcements, isn't notified about them,
-- and blocked can't message blocker or comment on blocker's entries.
CREATE TABLE user_blocks (
    blocker_id UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    blocked_id UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (blocker_id, blocked_id),
    CHECK (blocker_id <> blocked_id)
);
CREATE INDEX user_blocks_blocked_idx ON user_blocks (blocked_id);

-- A report to the server's admins. [snapshot] keeps what was written when it was reported, in case
-- it's edited or deleted afterwards.
CREATE TABLE content_reports (
    id             UUID PRIMARY KEY,
    reporter_id    UUID REFERENCES users (id) ON DELETE SET NULL,
    target_kind    TEXT NOT NULL,            -- comment | announcement | user
    target_id      UUID NOT NULL,
    target_user_id UUID REFERENCES users (id) ON DELETE SET NULL,
    reason         TEXT NOT NULL,
    details        TEXT,
    snapshot       TEXT,
    status         TEXT NOT NULL DEFAULT 'open', -- open | dismissed | removed | disabled
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    handled_by     UUID REFERENCES users (id) ON DELETE SET NULL,
    handled_at     TIMESTAMPTZ
);
CREATE INDEX content_reports_open_idx ON content_reports (created_at) WHERE status = 'open';

-- Coach-made groups of members (used for tasks now; announcements and threads later).
CREATE TABLE member_groups (
    id         UUID PRIMARY KEY,
    name       TEXT NOT NULL,
    created_by UUID REFERENCES users (id) ON DELETE SET NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE TABLE member_group_members (
    group_id  UUID NOT NULL REFERENCES member_groups (id) ON DELETE CASCADE,
    member_id UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    PRIMARY KEY (group_id, member_id)
);
CREATE INDEX member_group_members_member_idx ON member_group_members (member_id);

-- Daily tasks a coach sets for one member or a group: once, every day or on weekdays.
CREATE TABLE tasks (
    id          UUID PRIMARY KEY,
    created_by  UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    member_id   UUID REFERENCES users (id) ON DELETE CASCADE,
    group_id    UUID REFERENCES member_groups (id) ON DELETE CASCADE,
    title       TEXT NOT NULL,
    details     TEXT,
    start_date  DATE NOT NULL,
    repeat      TEXT NOT NULL DEFAULT 'ONCE',
    until_date  DATE,
    auto        JSONB,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    deleted     BOOLEAN NOT NULL DEFAULT FALSE,
    CHECK ((member_id IS NULL) <> (group_id IS NULL))
);
CREATE INDEX tasks_member_idx ON tasks (member_id) WHERE NOT deleted;
CREATE INDEX tasks_group_idx ON tasks (group_id) WHERE NOT deleted;

-- One task for one member on one day: whether it's done, and the anchor for its comment thread.
CREATE TABLE task_instances (
    id        UUID PRIMARY KEY,
    task_id   UUID NOT NULL REFERENCES tasks (id) ON DELETE CASCADE,
    member_id UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    day       DATE NOT NULL,
    done_at   TIMESTAMPTZ,
    UNIQUE (task_id, member_id, day)
);

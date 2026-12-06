-- Announcements and tasks can go to any mix of members and groups, not just one of either.
-- Each row of an audience table is one member or one group.

ALTER TABLE group_posts ALTER COLUMN group_id DROP NOT NULL;
ALTER TABLE group_posts ADD COLUMN edited_at TIMESTAMPTZ;

CREATE TABLE post_audience (
    post_id   UUID NOT NULL REFERENCES group_posts (id) ON DELETE CASCADE,
    member_id UUID REFERENCES users (id) ON DELETE CASCADE,
    group_id  UUID REFERENCES member_groups (id) ON DELETE CASCADE,
    CHECK ((member_id IS NULL) <> (group_id IS NULL))
);
CREATE UNIQUE INDEX post_audience_member_idx ON post_audience (post_id, member_id) WHERE member_id IS NOT NULL;
CREATE UNIQUE INDEX post_audience_group_idx ON post_audience (post_id, group_id) WHERE group_id IS NOT NULL;
CREATE INDEX post_audience_by_member ON post_audience (member_id) WHERE member_id IS NOT NULL;
CREATE INDEX post_audience_by_group ON post_audience (group_id) WHERE group_id IS NOT NULL;
INSERT INTO post_audience (post_id, group_id) SELECT id, group_id FROM group_posts WHERE group_id IS NOT NULL;

ALTER TABLE tasks DROP CONSTRAINT IF EXISTS tasks_check;
CREATE TABLE task_audience (
    task_id   UUID NOT NULL REFERENCES tasks (id) ON DELETE CASCADE,
    member_id UUID REFERENCES users (id) ON DELETE CASCADE,
    group_id  UUID REFERENCES member_groups (id) ON DELETE CASCADE,
    CHECK ((member_id IS NULL) <> (group_id IS NULL))
);
CREATE UNIQUE INDEX task_audience_member_idx ON task_audience (task_id, member_id) WHERE member_id IS NOT NULL;
CREATE UNIQUE INDEX task_audience_group_idx ON task_audience (task_id, group_id) WHERE group_id IS NOT NULL;
CREATE INDEX task_audience_by_member ON task_audience (member_id) WHERE member_id IS NOT NULL;
CREATE INDEX task_audience_by_group ON task_audience (group_id) WHERE group_id IS NOT NULL;
INSERT INTO task_audience (task_id, member_id) SELECT id, member_id FROM tasks WHERE member_id IS NOT NULL;
INSERT INTO task_audience (task_id, group_id) SELECT id, group_id FROM tasks WHERE group_id IS NOT NULL;

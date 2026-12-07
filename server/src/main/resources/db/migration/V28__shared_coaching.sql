-- Several coaches can share members (e.g. a gym's 12-week program) without all of them being notified.

-- Whether this coach is told about the member's new entries and comment threads. Access is the same either way.
ALTER TABLE coach_assignments ADD COLUMN notify BOOLEAN NOT NULL DEFAULT TRUE;

-- More coaches for a group, besides the one who made it.
CREATE TABLE member_group_coaches (
    group_id   UUID NOT NULL REFERENCES member_groups (id) ON DELETE CASCADE,
    coach_id   UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    added_by   UUID REFERENCES users (id) ON DELETE SET NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (group_id, coach_id)
);
CREATE INDEX member_group_coaches_coach_idx ON member_group_coaches (coach_id);

-- Every coach of a group: the one who made it and the ones added since.
CREATE VIEW group_coaches AS
    SELECT id AS group_id, created_by AS coach_id FROM member_groups WHERE created_by IS NOT NULL
    UNION
    SELECT group_id, coach_id FROM member_group_coaches;

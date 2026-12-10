-- Every coach of a group works with all of its members, as if assigned to each. The only difference
-- between a member's coaches is whether each is told about the member's new entries and comments.

-- Notifications for members a coach has through a group only (no assignment). Off unless turned on.
CREATE TABLE coach_notify (
    coach_id  UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    member_id UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    notify    BOOLEAN NOT NULL,
    PRIMARY KEY (coach_id, member_id)
);

-- Who coaches whom: assignments, plus every coach (still staff) of a group with each of its members.
CREATE VIEW coach_access AS
    SELECT a.coach_id, a.member_id, a.notify, a.created_at FROM coach_assignments a
    UNION ALL
    SELECT gc.coach_id, gm.member_id, coalesce(bool_or(n.notify), FALSE), min(g.created_at)
    FROM group_coaches gc
    JOIN member_groups g ON g.id = gc.group_id
    JOIN member_group_members gm ON gm.group_id = gc.group_id
    JOIN users u ON u.id = gc.coach_id AND u.role <> 'member'
    LEFT JOIN coach_notify n ON n.coach_id = gc.coach_id AND n.member_id = gm.member_id
    WHERE gm.member_id <> gc.coach_id
      AND NOT EXISTS (SELECT 1 FROM coach_assignments a WHERE a.coach_id = gc.coach_id AND a.member_id = gm.member_id)
    GROUP BY gc.coach_id, gm.member_id;

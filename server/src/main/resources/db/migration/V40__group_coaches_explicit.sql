-- A group's coaches are exactly the people added as its coaches. Who made the group plays no part
-- (created_by stays as a record only).
DROP VIEW coach_access;
DROP VIEW group_coaches;

CREATE VIEW group_coaches AS
    SELECT group_id, coach_id FROM member_group_coaches;

-- Unchanged from V38, recreated on the new group_coaches.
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

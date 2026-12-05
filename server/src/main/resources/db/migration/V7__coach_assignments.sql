-- Which members each coach may see. Set by admins; members can see their own coaches.
CREATE TABLE coach_assignments (
    coach_id    UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    member_id   UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    assigned_by UUID REFERENCES users (id) ON DELETE SET NULL,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (coach_id, member_id),
    CHECK (coach_id <> member_id)
);
CREATE INDEX coach_assignments_member_idx ON coach_assignments (member_id);

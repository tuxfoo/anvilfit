-- Meal plans: in a member's (or coach's) account; a coach gives a copy to a member or another coach.
CREATE TABLE meal_plans (
    id          UUID PRIMARY KEY,
    owner_id    UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    -- Who wrote it (a coach, for a plan given to or written for a member). Null once their account is gone.
    created_by  UUID REFERENCES users (id) ON DELETE SET NULL,
    plan        JSONB NOT NULL,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX meal_plans_owner_idx ON meal_plans (owner_id);

-- The one plan a member follows, from a start date.
CREATE TABLE meal_plan_active (
    user_id    UUID PRIMARY KEY REFERENCES users (id) ON DELETE CASCADE,
    plan_id    UUID NOT NULL REFERENCES meal_plans (id) ON DELETE CASCADE,
    start_date DATE NOT NULL
);

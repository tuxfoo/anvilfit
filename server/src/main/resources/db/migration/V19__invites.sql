-- Invite links: sign up even when registration is closed, as a member (optionally with a coach and
-- one of their groups) or as a coach. Never as an admin.
CREATE TABLE invites (
    id         UUID PRIMARY KEY,
    token      TEXT NOT NULL UNIQUE,
    created_by UUID REFERENCES users (id) ON DELETE CASCADE,
    role       TEXT NOT NULL CHECK (role IN ('member', 'coach')),
    coach_id   UUID REFERENCES users (id) ON DELETE SET NULL,
    group_id   UUID REFERENCES member_groups (id) ON DELETE SET NULL,
    email      TEXT,
    note       TEXT,
    max_uses   INT NOT NULL CHECK (max_uses BETWEEN 1 AND 1000),
    uses       INT NOT NULL DEFAULT 0,
    expires_at TIMESTAMPTZ NOT NULL,
    revoked    BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX invites_created_by_idx ON invites (created_by);

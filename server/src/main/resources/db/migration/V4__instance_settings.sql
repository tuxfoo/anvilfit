-- SPDX-License-Identifier: AGPL-3.0-or-later
-- Server-wide settings an admin can change at runtime (one row).
CREATE TABLE instance_settings (
    id          SMALLINT PRIMARY KEY DEFAULT 1 CHECK (id = 1),
    settings    JSONB NOT NULL,
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by  UUID REFERENCES users (id) ON DELETE SET NULL
);

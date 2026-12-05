-- SPDX-License-Identifier: AGPL-3.0-or-later
-- Roles replace the admin flag. Coaches can edit the portal's branding (and, later, see members
-- who share with them).
ALTER TABLE users ADD COLUMN role TEXT NOT NULL DEFAULT 'member' CHECK (role IN ('member', 'coach', 'admin'));
UPDATE users SET role = 'admin' WHERE is_admin;
ALTER TABLE users DROP COLUMN is_admin;

-- Uploaded images (portal logo now; entry photos later). Stored in the database so backups include
-- them. Every image is decoded and re-encoded on upload, which drops metadata (EXIF, GPS).
CREATE TABLE media (
    id            UUID PRIMARY KEY,
    owner_id      UUID REFERENCES users (id) ON DELETE CASCADE,
    content_type  TEXT NOT NULL,
    width         INT NOT NULL,
    height        INT NOT NULL,
    bytes         BYTEA NOT NULL,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Photos on records (food entries, workouts, progress photos) share the media table with the portal logo.
ALTER TABLE media ADD COLUMN purpose TEXT NOT NULL DEFAULT 'logo' CHECK (purpose IN ('logo', 'photo'));
ALTER TABLE media ADD COLUMN thumb BYTEA;
CREATE INDEX media_owner_idx ON media (owner_id, created_at);

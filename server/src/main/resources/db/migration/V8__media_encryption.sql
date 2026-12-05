-- Images are encrypted at rest (AES-256-GCM, key outside the database). Older rows are encrypted on startup.
ALTER TABLE media ADD COLUMN encrypted BOOLEAN NOT NULL DEFAULT FALSE;

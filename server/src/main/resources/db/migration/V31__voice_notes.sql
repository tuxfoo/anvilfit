-- Voice notes in messages: stored like photos (encrypted, counted in the owner's storage).
ALTER TABLE media DROP CONSTRAINT IF EXISTS media_purpose_check;
ALTER TABLE media ADD CONSTRAINT media_purpose_check CHECK (purpose IN ('logo', 'photo', 'voice'));
ALTER TABLE media ADD COLUMN duration_ms INT;
ALTER TABLE comments ADD COLUMN voice TEXT;
ALTER TABLE group_chat ADD COLUMN voice TEXT;

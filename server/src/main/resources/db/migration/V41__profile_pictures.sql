ALTER TABLE media DROP CONSTRAINT media_purpose_check;
ALTER TABLE media ADD CONSTRAINT media_purpose_check CHECK (purpose IN ('logo', 'photo', 'voice', 'profile'));
CREATE UNIQUE INDEX media_profile_owner ON media (owner_id) WHERE purpose = 'profile';

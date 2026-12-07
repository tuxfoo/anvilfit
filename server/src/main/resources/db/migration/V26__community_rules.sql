-- When the person last agreed to the server's community rules (null: not yet). Writing comments,
-- messages and announcements needs an agreement no older than the rules' last real change.
ALTER TABLE users ADD COLUMN rules_accepted_at TIMESTAMPTZ;

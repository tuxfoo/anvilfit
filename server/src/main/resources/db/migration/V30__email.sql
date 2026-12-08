-- Email: confirmed addresses, confirmation links, the SMTP password and daily digests.

-- When the account's email address was confirmed (a link sent to it was opened). Mail other than the
-- confirmation itself only goes to confirmed addresses.
ALTER TABLE users ADD COLUMN email_verified_at TIMESTAMPTZ;

CREATE TABLE email_verifications (
    token_hash BYTEA PRIMARY KEY,
    user_id    UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    email      TEXT NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX email_verifications_user_idx ON email_verifications (user_id);

-- Server secrets kept out of instance_settings (which admins read back): encrypted with the media key when there is one.
CREATE TABLE instance_secrets (
    name      TEXT PRIMARY KEY,
    value     BYTEA NOT NULL,
    encrypted BOOLEAN NOT NULL
);

-- The last day each person's daily digest went out (their own date).
CREATE TABLE email_digests (
    user_id      UUID PRIMARY KEY REFERENCES users (id) ON DELETE CASCADE,
    last_sent_on DATE NOT NULL,
    sent_at      TIMESTAMPTZ NOT NULL
);

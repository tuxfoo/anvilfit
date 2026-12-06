-- Two-step sign-in with an authenticator app (TOTP, RFC 6238). The secret is encrypted with the
-- server's key when it has one (totp_encrypted). totp_pending holds a secret being set up until the
-- first code confirms it. totp_last_step stops a code from being used twice.
ALTER TABLE users ADD COLUMN totp_secret BYTEA;
ALTER TABLE users ADD COLUMN totp_pending BYTEA;
ALTER TABLE users ADD COLUMN totp_encrypted BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE users ADD COLUMN totp_last_step BIGINT NOT NULL DEFAULT 0;

-- One-time recovery codes, stored as SHA-256 hashes (they are long and random, so no salt is needed).
CREATE TABLE totp_recovery_codes (
    user_id UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    code_hash BYTEA NOT NULL,
    PRIMARY KEY (user_id, code_hash)
);

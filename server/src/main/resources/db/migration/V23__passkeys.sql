-- Passkeys (WebAuthn). credential holds the authenticator's attested credential data (its id and
-- public key); nothing secret is stored. webauthn_handle is a random per-account id given to
-- authenticators instead of anything that identifies the person.
CREATE TABLE passkeys (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    credential_id BYTEA NOT NULL UNIQUE,
    credential BYTEA NOT NULL,
    sign_count BIGINT NOT NULL DEFAULT 0,
    label TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_used TIMESTAMPTZ
);
CREATE INDEX passkeys_user_idx ON passkeys (user_id);

ALTER TABLE users ADD COLUMN webauthn_handle BYTEA UNIQUE;

-- Sessions and phone-code (OTP) sign-in.
--
-- refresh_token: a long-lived token that can be exchanged for a new short-lived access token. Only a SHA-256 hash of the
-- token is stored, never the token itself. All tokens that descend from one sign-in share a family_id, so if an old token is
-- ever replayed the whole family can be revoked at once.
CREATE TABLE refresh_token (
    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id     UUID NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    family_id   UUID NOT NULL,
    token_hash  VARCHAR(64) NOT NULL UNIQUE,
    expires_at  TIMESTAMPTZ NOT NULL,
    revoked_at  TIMESTAMPTZ,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_refresh_token_user_id ON refresh_token (user_id);
CREATE INDEX idx_refresh_token_family_id ON refresh_token (family_id);

-- otp_challenge: one phone code sent to one phone number. Only a BCrypt hash of the code is stored. A challenge is valid for a
-- few minutes, allows a few guesses (attempts) and can be used once (consumed_at).
CREATE TABLE otp_challenge (
    id            UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    phone_number  VARCHAR(20) NOT NULL,
    code_hash     VARCHAR(255) NOT NULL,
    attempts      INTEGER NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    expires_at    TIMESTAMPTZ NOT NULL,
    consumed_at   TIMESTAMPTZ,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_otp_challenge_phone ON otp_challenge (phone_number, created_at DESC);

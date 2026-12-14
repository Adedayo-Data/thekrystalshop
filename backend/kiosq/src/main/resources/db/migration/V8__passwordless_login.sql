-- V8: passwordless seller login. Additive only: no existing table or column changes.
--
-- login_codes: one row per (email, purpose). A new request overwrites the row, so a seller never has two open
-- codes. A row exists before a seller does (a new email becomes a seller only after the correct code), so there
-- is no foreign key. code_hmac is HMAC-SHA256 with OTP_HMAC_KEY, never the code itself.
CREATE TABLE login_codes (
    id                UUID PRIMARY KEY,
    email_lower       VARCHAR(254) NOT NULL,
    purpose           VARCHAR(10)  NOT NULL CHECK (purpose IN ('LOGIN','STEP_UP')),
    code_hmac         VARCHAR(64)  NOT NULL,
    attempts          INTEGER      NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    created_at        TIMESTAMPTZ  NOT NULL,
    expires_at        TIMESTAMPTZ  NOT NULL,
    consumed_at       TIMESTAMPTZ,
    window_started_at TIMESTAMPTZ  NOT NULL,
    sends_in_window   INTEGER      NOT NULL DEFAULT 1 CHECK (sends_in_window >= 0),
    CONSTRAINT uq_login_codes_email_purpose UNIQUE (email_lower, purpose)
);
CREATE INDEX idx_login_codes_expires ON login_codes (expires_at);

-- refresh_tokens: one row per issued refresh token, stored as a SHA-256 hash (hex). family_id ties together every
-- token that came from one sign-in, so a replayed old token can revoke the whole chain.
CREATE TABLE refresh_tokens (
    id            UUID PRIMARY KEY,
    seller_id     UUID         NOT NULL REFERENCES sellers(id),
    family_id     UUID         NOT NULL,
    token_hash    VARCHAR(64)  NOT NULL,
    device_label  VARCHAR(80),
    created_at    TIMESTAMPTZ  NOT NULL,
    last_used_at  TIMESTAMPTZ  NOT NULL,
    expires_at    TIMESTAMPTZ  NOT NULL,
    rotated_at    TIMESTAMPTZ,
    revoked_at    TIMESTAMPTZ,
    CONSTRAINT uq_refresh_tokens_hash UNIQUE (token_hash)
);
CREATE INDEX idx_refresh_tokens_seller ON refresh_tokens (seller_id);
CREATE INDEX idx_refresh_tokens_family ON refresh_tokens (family_id);
CREATE INDEX idx_refresh_tokens_expires ON refresh_tokens (expires_at);

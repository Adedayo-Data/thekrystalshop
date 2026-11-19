-- Order lifecycle and escrow schema. All money columns are BIGINT kobo.
-- Never edit this file after it has been applied; add a new V<n>__ file instead.

-- admins: independent of sellers (no foreign key either way, no role column on sellers)
CREATE TABLE admins (
    id              UUID PRIMARY KEY,
    email           VARCHAR(254) NOT NULL UNIQUE,
    password_hash   VARCHAR(100) NOT NULL,                  -- BCrypt
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE TABLE sellers (
    id              UUID PRIMARY KEY,
    email           VARCHAR(254) NOT NULL UNIQUE,
    password_hash   VARCHAR(100) NOT NULL,                  -- BCrypt
    display_name    VARCHAR(100) NOT NULL,
    bank_name       VARCHAR(100),
    account_number  VARCHAR(10),
    account_name    VARCHAR(100),
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT seller_bank_all_or_none CHECK (
        (bank_name IS NULL AND account_number IS NULL AND account_name IS NULL)
        OR (bank_name IS NOT NULL AND account_number IS NOT NULL AND account_name IS NOT NULL
            AND account_number ~ '^[0-9]{10}$'
            AND char_length(bank_name) BETWEEN 1 AND 100
            AND char_length(account_name) BETWEEN 1 AND 100))
);

CREATE TABLE products (
    id                  UUID PRIMARY KEY,
    seller_id           UUID NOT NULL REFERENCES sellers(id),
    name                VARCHAR(150) NOT NULL,
    description         TEXT,
    image_url           VARCHAR(2048),
    asking_price_kobo   BIGINT NOT NULL CHECK (asking_price_kobo >= 0),
    floor_price_kobo    BIGINT NOT NULL CHECK (floor_price_kobo >= 0),
    active              BOOLEAN NOT NULL DEFAULT TRUE,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT floor_not_above_asking CHECK (floor_price_kobo <= asking_price_kobo)
);

CREATE TABLE orders (
    id                      UUID PRIMARY KEY,
    product_id              UUID NOT NULL REFERENCES products(id),
    seller_id               UUID NOT NULL REFERENCES sellers(id),
    state                   VARCHAR(12) NOT NULL CHECK (state IN
        ('CREATED','PAID','DISPATCHED','DELIVERED','RELEASABLE','PAID_OUT','DISPUTED','REFUNDED','CANCELLED','EXPIRED')),
    -- snapshot money (kobo)
    item_price_kobo         BIGINT NOT NULL CHECK (item_price_kobo >= 0),
    buyer_fee_kobo          BIGINT NOT NULL CHECK (buyer_fee_kobo >= 0),
    seller_fee_kobo         BIGINT NOT NULL CHECK (seller_fee_kobo >= 0),
    total_kobo              BIGINT NOT NULL CHECK (total_kobo >= 0),
    CONSTRAINT total_is_price_plus_buyer_fee CHECK (total_kobo = item_price_kobo + buyer_fee_kobo),
    CONSTRAINT seller_fee_within_price      CHECK (seller_fee_kobo <= item_price_kobo),
    -- buyer contact
    buyer_name              VARCHAR(100) NOT NULL,
    buyer_phone             VARCHAR(20)  NOT NULL,
    delivery_address        VARCHAR(300) NOT NULL,
    -- access and payment
    access_token_hash       CHAR(64)     NOT NULL,           -- hex SHA-256
    payment_reference       VARCHAR(100) UNIQUE,             -- NULL until the first payment initiation; UNIQUE allows many NULLs
    checkout_link           VARCHAR(2048),                   -- Flutterwave hosted-checkout URL, set by the first successful initiation
    CONSTRAINT reference_once_paid CHECK (
        state IN ('CREATED','EXPIRED','CANCELLED') OR payment_reference IS NOT NULL),
    -- encrypted delivery PIN (AES-256-GCM); NULL until PAID
    pin_ciphertext          BYTEA CHECK (pin_ciphertext IS NULL OR octet_length(pin_ciphertext) = 4),
    pin_iv                  BYTEA CHECK (pin_iv IS NULL OR octet_length(pin_iv) = 12),
    pin_tag                 BYTEA CHECK (pin_tag IS NULL OR octet_length(pin_tag) = 16),
    failed_pin_attempts     INTEGER NOT NULL DEFAULT 0 CHECK (failed_pin_attempts BETWEEN 0 AND 5),
    pin_locked              BOOLEAN NOT NULL DEFAULT FALSE,
    -- dispatch
    delivery_method         VARCHAR(15) CHECK (delivery_method IN ('SELLER','TRUSTED_PERSON','COURIER')),
    packed_photo_url        VARCHAR(2048),
    -- release bookkeeping
    confirm_request_count   INTEGER NOT NULL DEFAULT 0 CHECK (confirm_request_count >= 0),
    last_confirm_request_at TIMESTAMPTZ,
    -- payout / refund records
    payout_reference        VARCHAR(100),
    paid_out_by             UUID REFERENCES admins(id),      -- Admin_Identity
    -- timestamps (UTC)
    created_at              TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at              TIMESTAMPTZ NOT NULL,
    paid_at                 TIMESTAMPTZ,
    dispatched_at           TIMESTAMPTZ,
    delivered_at            TIMESTAMPTZ,
    inspection_deadline     TIMESTAMPTZ,
    releasable_at           TIMESTAMPTZ,
    paid_out_at             TIMESTAMPTZ,
    version                 BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT pin_columns_together CHECK (
        (pin_ciphertext IS NULL) = (pin_iv IS NULL) AND (pin_iv IS NULL) = (pin_tag IS NULL))
);
-- Customer_Email_Alias collision guard: no two orders share the first 12 hex characters of the id
CREATE UNIQUE INDEX uq_orders_email_short_id ON orders ((substr(replace(id::text, '-', ''), 1, 12)));
CREATE INDEX idx_orders_state_deadline ON orders (state, inspection_deadline);
CREATE INDEX idx_orders_state_expires  ON orders (state, expires_at);
CREATE INDEX idx_orders_state_releasable ON orders (state, releasable_at);

CREATE TABLE ledger_entries (
    id               BIGSERIAL PRIMARY KEY,
    order_id         UUID NOT NULL REFERENCES orders(id),
    entry_type       VARCHAR(20) NOT NULL CHECK (entry_type IN ('PAYMENT_RECEIVED','PAYOUT','FEE','REFUND')),
    amount_kobo      BIGINT NOT NULL,                          -- signed; the only money column allowed below 0
    idempotency_key  VARCHAR(80) NOT NULL UNIQUE,              -- order_id || ':' || entry_type
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ledger_sign_by_type CHECK (
        (entry_type = 'PAYMENT_RECEIVED' AND amount_kobo > 0) OR
        (entry_type IN ('PAYOUT','FEE','REFUND') AND amount_kobo < 0)),
    CONSTRAINT ledger_one_per_type UNIQUE (order_id, entry_type)
);
CREATE INDEX idx_ledger_order ON ledger_entries (order_id);

-- append-only: one shared function blocks UPDATE, DELETE and TRUNCATE on ledger_entries and audit_entries
CREATE FUNCTION forbid_append_only_change() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION '% is append-only', TG_TABLE_NAME USING ERRCODE = 'P0001';
END; $$ LANGUAGE plpgsql;

CREATE TRIGGER ledger_no_update_delete
    BEFORE UPDATE OR DELETE ON ledger_entries
    FOR EACH ROW EXECUTE FUNCTION forbid_append_only_change();

CREATE TRIGGER ledger_no_truncate
    BEFORE TRUNCATE ON ledger_entries
    FOR EACH STATEMENT EXECUTE FUNCTION forbid_append_only_change();

CREATE TABLE disputes (
    id                       UUID PRIMARY KEY,
    order_id                 UUID NOT NULL UNIQUE REFERENCES orders(id),
    reason                   VARCHAR(25) NOT NULL CHECK (reason IN
        ('NOT_DELIVERED_OR_DELAYED','NOT_AS_DESCRIBED','DAMAGED','OTHER')),
    note                     VARCHAR(1000),
    photo_urls               TEXT[] NOT NULL DEFAULT '{}' CHECK (cardinality(photo_urls) <= 5),
    status                   VARCHAR(20) NOT NULL DEFAULT 'OPEN'
                             CHECK (status IN ('OPEN','RESOLVED_REFUND','RESOLVED_RELEASE')),
    refund_transfer_reference VARCHAR(100),
    resolved_by              UUID REFERENCES admins(id),     -- Admin_Identity
    resolved_at              TIMESTAMPTZ,
    created_at               TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT photos_unless_not_delivered CHECK (
        reason = 'NOT_DELIVERED_OR_DELAYED' OR cardinality(photo_urls) >= 1)
);
CREATE INDEX idx_disputes_status_created ON disputes (status, created_at);

CREATE TABLE audit_entries (
    id          BIGSERIAL PRIMARY KEY,
    order_id    UUID REFERENCES orders(id),                    -- NULL for unknown-reference webhooks
    action      VARCHAR(40) NOT NULL,
    actor_type  VARCHAR(10) NOT NULL CHECK (actor_type IN ('BUYER','SELLER','ADMIN','SYSTEM','WEBHOOK')),
    actor_id    VARCHAR(64),                                   -- seller id for SELLER; NULL for others
    admin_id    UUID REFERENCES admins(id),                    -- Admin_Identity, set exactly when actor_type = 'ADMIN'
    from_state  VARCHAR(12),
    to_state    VARCHAR(12),
    details     JSONB,                                         -- never holds PIN, ciphertext, key, token or secret
    dedupe_key  VARCHAR(120) UNIQUE,                           -- for "write once" rows (unknown ref, flagged payment)
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT audit_admin_identity CHECK ((actor_type = 'ADMIN') = (admin_id IS NOT NULL))
);
CREATE INDEX idx_audit_order ON audit_entries (order_id, created_at);

-- immutable: a rejected UPDATE, DELETE or TRUNCATE raises an error and leaves every row unchanged
CREATE TRIGGER audit_no_update_delete
    BEFORE UPDATE OR DELETE ON audit_entries
    FOR EACH ROW EXECUTE FUNCTION forbid_append_only_change();

CREATE TRIGGER audit_no_truncate
    BEFORE TRUNCATE ON audit_entries
    FOR EACH STATEMENT EXECUTE FUNCTION forbid_append_only_change();

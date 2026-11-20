-- V2: store name, WhatsApp phone and the lookup indexes for the auth and catalog endpoints.
-- Never edit this file after it has been applied; add a new V<n>__ file instead.

ALTER TABLE sellers ADD COLUMN store_name     VARCHAR(100);
ALTER TABLE sellers ADD COLUMN whatsapp_phone VARCHAR(20);

-- Existing rows: the store name starts as the display name; the phone stays NULL.
UPDATE sellers SET store_name = COALESCE(NULLIF(btrim(display_name), ''), 'Store');

ALTER TABLE sellers ALTER COLUMN store_name SET NOT NULL;

ALTER TABLE sellers ADD CONSTRAINT sellers_store_name_length
    CHECK (char_length(store_name) BETWEEN 1 AND 100);
-- Same pattern as OrderService / PhoneNormalizer: (+234|234|0), then 7, 8 or 9, then 0 or 1, then 8 digits.
ALTER TABLE sellers ADD CONSTRAINT sellers_whatsapp_phone_format
    CHECK (whatsapp_phone IS NULL OR whatsapp_phone ~ '^(\+234|234|0)[789][01][0-9]{8}$');

-- Legacy inserts (raw SQL that does not know about store_name) get the display name.
-- The application always supplies store_name itself; NOT NULL above is still enforced.
CREATE FUNCTION sellers_default_store_name() RETURNS trigger AS $$
BEGIN
    IF NEW.store_name IS NULL THEN
        NEW.store_name := COALESCE(NULLIF(btrim(NEW.display_name), ''), 'Store');
    END IF;
    RETURN NEW;
END; $$ LANGUAGE plpgsql;

CREATE TRIGGER sellers_default_store_name
    BEFORE INSERT ON sellers
    FOR EACH ROW EXECUTE FUNCTION sellers_default_store_name();

-- Case-insensitive email uniqueness (V1 only has a case-sensitive UNIQUE on email).
CREATE UNIQUE INDEX uq_sellers_email_lower ON sellers (lower(email));
-- One seller per WhatsApp number; any number of sellers may have NULL.
CREATE UNIQUE INDEX uq_sellers_whatsapp_phone ON sellers (whatsapp_phone) WHERE whatsapp_phone IS NOT NULL;

-- V1 has no index on orders.seller_id.
CREATE INDEX idx_orders_seller_state    ON orders (seller_id, state);
CREATE INDEX idx_orders_seller_created  ON orders (seller_id, created_at DESC);
CREATE INDEX idx_products_seller_created ON products (seller_id, created_at DESC);

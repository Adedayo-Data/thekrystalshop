-- V4: a unique, readable store slug for public store links (/s/<slug>).
ALTER TABLE sellers ADD COLUMN store_slug VARCHAR(60);

-- Existing sellers: slug from the store name in kebab-case. A duplicate or reserved word gets a short id suffix.
WITH base AS (
    SELECT id, created_at,
           COALESCE(NULLIF(trim(both '-' FROM regexp_replace(lower(store_name), '[^a-z0-9]+', '-', 'g')), ''), 'store') AS s
    FROM sellers
), ranked AS (
    SELECT id, left(s, 50) AS s,
           row_number() OVER (PARTITION BY left(s, 50) ORDER BY created_at, id) AS rn
    FROM base
)
UPDATE sellers
SET store_slug = CASE
        WHEN r.rn = 1 AND r.s NOT IN ('admin','app','api','login','signup','s','p','o','orders','terms','privacy','auth','stores','support','kiosq')
            THEN r.s
        ELSE r.s || '-' || substr(replace(sellers.id::text, '-', ''), 1, 6)
    END
FROM ranked r
WHERE sellers.id = r.id;

ALTER TABLE sellers ALTER COLUMN store_slug SET NOT NULL;
ALTER TABLE sellers ADD CONSTRAINT sellers_store_slug_format
    CHECK (store_slug ~ '^[a-z0-9]+(-[a-z0-9]+)*$' AND char_length(store_slug) BETWEEN 1 AND 60);
CREATE UNIQUE INDEX uq_sellers_store_slug ON sellers (lower(store_slug));

-- Legacy inserts that do not know about store_slug get one derived from the store name and the id.
CREATE FUNCTION sellers_default_store_slug() RETURNS trigger AS $$
BEGIN
    IF NEW.store_slug IS NULL THEN
        NEW.store_slug := left(COALESCE(NULLIF(trim(both '-' FROM regexp_replace(lower(NEW.store_name), '[^a-z0-9]+', '-', 'g')), ''), 'store'), 50)
                          || '-' || substr(replace(NEW.id::text, '-', ''), 1, 6);
    END IF;
    RETURN NEW;
END; $$ LANGUAGE plpgsql;
-- Runs after the store name default trigger (triggers fire in name order).
CREATE TRIGGER sellers_default_store_slug
    BEFORE INSERT ON sellers
    FOR EACH ROW EXECUTE FUNCTION sellers_default_store_slug();

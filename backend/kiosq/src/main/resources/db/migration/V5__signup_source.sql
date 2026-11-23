-- V5: where a seller signed up from. A short tag from a ?ref= link, for example an ambassador's code.
-- Not personal data. NULL means no tag.
ALTER TABLE sellers ADD COLUMN signup_source VARCHAR(40);
ALTER TABLE sellers ADD CONSTRAINT sellers_signup_source_format
    CHECK (signup_source IS NULL OR signup_source ~ '^[a-z0-9_-]{1,40}$');
CREATE INDEX idx_sellers_signup_source ON sellers (signup_source);

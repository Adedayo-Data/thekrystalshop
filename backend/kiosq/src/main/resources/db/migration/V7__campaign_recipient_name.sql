-- V7: keep the seller's full name with each campaign recipient, so {{name}} can be used in the subject and body.
-- Rows created before this migration have no name and fall back to "there".
ALTER TABLE email_campaign_recipients ADD COLUMN display_name VARCHAR(100);

-- V6: admin email campaigns sent to all sellers. One row per campaign, one row per seller who receives it.
-- Recipients are a snapshot taken when the campaign is created. The sender job works through PENDING rows,
-- so a restart or a sleeping server resumes where it stopped.
CREATE TABLE email_campaigns (
    id            UUID PRIMARY KEY,
    subject       VARCHAR(150) NOT NULL,
    html_body     TEXT         NOT NULL,
    created_by    UUID         NOT NULL REFERENCES admins(id),
    status        VARCHAR(12)  NOT NULL DEFAULT 'SENDING' CHECK (status IN ('SENDING','COMPLETED')),
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    completed_at  TIMESTAMPTZ
);
CREATE INDEX idx_email_campaigns_status ON email_campaigns (status);

CREATE TABLE email_campaign_recipients (
    id           BIGSERIAL PRIMARY KEY,
    campaign_id  UUID         NOT NULL REFERENCES email_campaigns(id),
    seller_id    UUID         NOT NULL REFERENCES sellers(id),
    email        VARCHAR(254) NOT NULL,
    store_name   VARCHAR(100) NOT NULL,
    status       VARCHAR(10)  NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING','SENT','FAILED')),
    attempts     INTEGER      NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    error        VARCHAR(100),
    sent_at      TIMESTAMPTZ,
    CONSTRAINT uq_campaign_recipient UNIQUE (campaign_id, seller_id)
);
CREATE INDEX idx_campaign_recipients_status ON email_campaign_recipients (campaign_id, status);

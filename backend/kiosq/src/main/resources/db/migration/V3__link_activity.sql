-- Anonymous link activity for the admin. One row per visitor, product, event type and day.
-- No IP address and no personal data: visitor_id is a random id kept in the visitor's browser.
CREATE TABLE product_events (
    id          BIGSERIAL PRIMARY KEY,
    product_id  UUID        NOT NULL REFERENCES products(id),
    seller_id   UUID        NOT NULL REFERENCES sellers(id),
    event_type  VARCHAR(20) NOT NULL CHECK (event_type IN ('VIEW', 'BUY_TAP')),
    visitor_id  VARCHAR(64) NOT NULL,
    event_day   DATE        NOT NULL,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_product_event_per_day UNIQUE (product_id, event_type, visitor_id, event_day)
);

CREATE INDEX ix_product_events_product_created ON product_events (product_id, created_at);

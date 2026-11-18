CREATE TABLE notification_preferences (
    customer_id TEXT PRIMARY KEY,
    email BOOLEAN NOT NULL,
    sms BOOLEAN NOT NULL,
    picked_up BOOLEAN NOT NULL,
    out_for_delivery BOOLEAN NOT NULL,
    delivered BOOLEAN NOT NULL,
    failed BOOLEAN NOT NULL
);

CREATE TABLE customer_notifications (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    customer_id TEXT NOT NULL,
    tracking_number TEXT NOT NULL,
    status TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    read_at TIMESTAMPTZ
);
CREATE INDEX customer_notifications_feed_idx ON customer_notifications (customer_id, id DESC);

CREATE TABLE merchant_webhook_endpoints (
    merchant_id TEXT PRIMARY KEY,
    endpoint TEXT NOT NULL
);

CREATE TABLE webhook_deliveries (
    id UUID PRIMARY KEY,
    merchant_id TEXT NOT NULL REFERENCES merchant_webhook_endpoints (merchant_id),
    endpoint TEXT NOT NULL,
    tracking_number TEXT,
    new_status TEXT,
    CHECK ((tracking_number IS NULL) = (new_status IS NULL)),
    result TEXT NOT NULL CHECK (result IN ('PENDING', 'RETRYING', 'SUCCESS', 'FAILED', 'DISCARDED')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    attempts_in_cycle INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX webhook_deliveries_merchant_idx ON webhook_deliveries (merchant_id, created_at DESC);
CREATE INDEX webhook_deliveries_ready_idx ON webhook_deliveries (next_attempt_at)
    WHERE result IN ('PENDING', 'RETRYING');

CREATE TABLE webhook_delivery_attempts (
    delivery_id UUID NOT NULL REFERENCES webhook_deliveries (id),
    attempt INTEGER NOT NULL,
    attempted_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    http_status INTEGER,
    error TEXT,
    PRIMARY KEY (delivery_id, attempt)
);

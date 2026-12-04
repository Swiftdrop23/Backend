-- Member 10: optional SMS alerts to the recipient (chosen by the sender when creating the delivery).
CREATE TABLE IF NOT EXISTS recipient_alerts (
    parcel_id        BIGINT PRIMARY KEY REFERENCES parcels(id) ON DELETE CASCADE,
    picked_up        BOOLEAN NOT NULL DEFAULT FALSE,
    out_for_delivery BOOLEAN NOT NULL DEFAULT FALSE,
    delivered        BOOLEAN NOT NULL DEFAULT FALSE,
    updated_at       TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Log of alerts sent (or prepared) for recipients. result: SENT (gateway accepted), LOGGED (no SMS gateway
-- configured, demo mode) or FAILED.
CREATE TABLE IF NOT EXISTS recipient_notifications (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    parcel_id       BIGINT NOT NULL REFERENCES parcels(id) ON DELETE CASCADE,
    tracking_number TEXT NOT NULL,
    phone           TEXT NOT NULL,
    status          TEXT NOT NULL,
    message         TEXT NOT NULL,
    result          TEXT NOT NULL CHECK (result IN ('SENT', 'LOGGED', 'FAILED')),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (parcel_id, status)
);

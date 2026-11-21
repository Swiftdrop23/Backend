-- Member 10: shop orders carry the shopper's email (status emails) and mobile number (for the courier).
ALTER TABLE merchant_orders ADD COLUMN IF NOT EXISTS recipient_email VARCHAR(254);
ALTER TABLE merchant_orders ADD COLUMN IF NOT EXISTS recipient_phone VARCHAR(40);

-- Log of status emails sent to shoppers. result: SENT, LOGGED (no mail account configured, demo mode) or FAILED.
CREATE TABLE IF NOT EXISTS shopper_email_notifications (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    parcel_id       BIGINT NOT NULL REFERENCES parcels(id) ON DELETE CASCADE,
    tracking_number TEXT NOT NULL,
    email           TEXT NOT NULL,
    status          TEXT NOT NULL,
    subject         TEXT NOT NULL,
    result          TEXT NOT NULL CHECK (result IN ('SENT', 'LOGGED', 'FAILED')),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (parcel_id, status)
);

-- Courier screen: the shopper's mobile number for merchant parcels (extends the V19 trigger).
CREATE OR REPLACE FUNCTION fill_courier_delivery_details() RETURNS trigger AS $$
DECLARE
    v_phone  TEXT;
    v_weight NUMERIC;
BEGIN
    IF NEW.receiver_phone IS NULL OR NEW.weight_kg IS NULL THEN
        SELECT c.recipient_phone, q.weight_kg
          INTO v_phone, v_weight
          FROM parcel_confirmations c
          JOIN delivery_quotes q ON q.id = c.quote_id
         WHERE c.parcel_id = NEW.parcel_id
         LIMIT 1;
        IF FOUND THEN
            NEW.receiver_phone := COALESCE(NEW.receiver_phone, v_phone);
            NEW.weight_kg      := COALESCE(NEW.weight_kg, v_weight);
        ELSE
            SELECT mo.recipient_phone, mo.weight_kg INTO v_phone, v_weight
              FROM merchant_orders mo WHERE mo.parcel_id = NEW.parcel_id LIMIT 1;
            IF FOUND THEN
                NEW.receiver_phone := COALESCE(NEW.receiver_phone, v_phone);
                NEW.weight_kg      := COALESCE(NEW.weight_kg, v_weight);
            END IF;
        END IF;
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

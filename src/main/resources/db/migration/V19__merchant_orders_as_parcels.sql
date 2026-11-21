-- Member 10: merchant API orders were saved only in merchant_orders, so they never reached the dispatcher.
-- New orders now create their parcel in code (MerchantOrderController). This migration:
--   1. creates the missing parcel for existing merchant orders and links it (parcel_id),
--   2. lets the courier screen show the weight of merchant parcels (extends the V18 trigger).

-- 1. Parcels for existing merchant orders -----------------------------------------------------------------
INSERT INTO parcels (tracking_number, sender_name, receiver_name, receiver_address, status, created_at)
SELECT mo.tracking_number,
       COALESCE(m.business_name, 'Merchant #' || mo.merchant_id),
       COALESCE(NULLIF(btrim(mo.recipient_name), ''), 'Recipient'),
       COALESCE(NULLIF(btrim(mo.dropoff_address), ''), 'Address not provided'),
       'CREATED',
       mo.created_at AT TIME ZONE 'UTC'
FROM merchant_orders mo
LEFT JOIN merchants m ON m.id = mo.merchant_id
WHERE mo.parcel_id IS NULL
  AND mo.tracking_number IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM parcels p WHERE p.tracking_number = mo.tracking_number);

UPDATE merchant_orders mo
   SET parcel_id = p.id
  FROM parcels p
 WHERE mo.parcel_id IS NULL
   AND p.tracking_number = mo.tracking_number;

-- 2. Courier deliveries: weight from the merchant order when there is no customer booking ------------------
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
            SELECT mo.weight_kg INTO v_weight FROM merchant_orders mo WHERE mo.parcel_id = NEW.parcel_id LIMIT 1;
            IF FOUND THEN
                NEW.weight_kg := COALESCE(NEW.weight_kg, v_weight);
            END IF;
        END IF;
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

UPDATE courier_deliveries d
   SET weight_kg = mo.weight_kg
  FROM merchant_orders mo
 WHERE mo.parcel_id = d.parcel_id
   AND d.weight_kg IS NULL;

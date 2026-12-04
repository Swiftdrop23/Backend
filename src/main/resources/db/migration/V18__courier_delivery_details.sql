-- Member 10: the courier screen showed "Weight not provided" and "Phone number not provided" for parcels
-- created by the customer flow. The dispatcher creates the courier_deliveries row with only the parcel,
-- courier, date and status, while the customer's weight and recipient phone live in delivery_quotes and
-- parcel_confirmations (Member 2's tables). This fills them in at the database level, so no Java code and
-- no existing test changes. Values already present on courier_deliveries are never overwritten.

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
        END IF;
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS courier_delivery_details_fill ON courier_deliveries;
CREATE TRIGGER courier_delivery_details_fill
    BEFORE INSERT ON courier_deliveries
    FOR EACH ROW EXECUTE FUNCTION fill_courier_delivery_details();

-- Rows the dispatcher already created.
UPDATE courier_deliveries d
   SET receiver_phone = COALESCE(d.receiver_phone, c.recipient_phone),
       weight_kg      = COALESCE(d.weight_kg, q.weight_kg)
  FROM parcel_confirmations c
  JOIN delivery_quotes q ON q.id = c.quote_id
 WHERE c.parcel_id = d.parcel_id
   AND (d.receiver_phone IS NULL OR d.weight_kg IS NULL);

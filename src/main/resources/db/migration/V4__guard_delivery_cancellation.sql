-- Provisional lifecycle contract: CREATED/PENDING precede pickup; CANCELLED is terminal.
-- Only quote-confirmed Member 2 parcels participate; legacy parcel status writers
-- retain their existing behavior. Does not modify or backfill existing rows.
CREATE FUNCTION guard_delivery_cancellation() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM parcel_confirmations WHERE parcel_id = OLD.id) THEN
        RETURN NEW;
    END IF;
    IF NEW.status IN ('CREATED','PENDING') AND OLD.status IN
        ('PICKED_UP','IN_TRANSIT','OUT_FOR_DELIVERY','DELIVERED') THEN
        RAISE EXCEPTION 'Pickup history cannot regress to a pre-pickup state' USING ERRCODE = '23514';
    END IF;
    IF OLD.status = 'CANCELLED' AND NEW.status <> 'CANCELLED' THEN
        RAISE EXCEPTION 'Cancelled deliveries cannot be reopened' USING ERRCODE = '23514';
    END IF;
    IF NEW.status = 'CANCELLED' AND OLD.status NOT IN ('CREATED','PENDING','CANCELLED') THEN
        RAISE EXCEPTION 'Deliveries cannot be cancelled after pickup' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER parcels_cancellation_guard BEFORE UPDATE OF status ON parcels
    FOR EACH ROW EXECUTE FUNCTION guard_delivery_cancellation();

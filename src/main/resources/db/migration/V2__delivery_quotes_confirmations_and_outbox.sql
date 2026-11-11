-- Existing rows are retained. No synthetic owners, fees, or quotes are backfilled.
ALTER TABLE parcels ALTER COLUMN sender_name TYPE TEXT;
ALTER TABLE parcels ALTER COLUMN receiver_name TYPE TEXT;
ALTER TABLE parcels ALTER COLUMN receiver_address TYPE TEXT;
ALTER TABLE parcels DROP CONSTRAINT parcels_status_check;
ALTER TABLE parcels ADD CONSTRAINT parcels_status_check CHECK (status IN
    ('CREATED','PENDING','PICKED_UP','IN_TRANSIT','OUT_FOR_DELIVERY','DELIVERED','CANCELLED'));

CREATE TABLE delivery_quotes (
    id UUID PRIMARY KEY,
    customer_id TEXT NOT NULL CHECK (btrim(customer_id) <> ''),
    pickup_address TEXT NOT NULL CHECK (btrim(pickup_address) <> ''),
    dropoff_address TEXT NOT NULL CHECK (btrim(dropoff_address) <> ''),
    weight_kg NUMERIC NOT NULL CHECK (weight_kg > 0 AND weight_kg < 'Infinity'::numeric),
    length_cm NUMERIC NOT NULL CHECK (length_cm > 0 AND length_cm < 'Infinity'::numeric),
    width_cm NUMERIC NOT NULL CHECK (width_cm > 0 AND width_cm < 'Infinity'::numeric),
    height_cm NUMERIC NOT NULL CHECK (height_cm > 0 AND height_cm < 'Infinity'::numeric),
    pickup_zone_id TEXT NOT NULL CHECK (btrim(pickup_zone_id) <> ''),
    dropoff_zone_id TEXT NOT NULL CHECK (btrim(dropoff_zone_id) <> ''),
    configuration_revision TEXT NOT NULL CHECK (btrim(configuration_revision) <> ''),
    fee_amount NUMERIC NOT NULL CHECK (fee_amount >= 0 AND fee_amount < 'Infinity'::numeric),
    fee_currency VARCHAR(3) NOT NULL CHECK (fee_currency ~ '^[A-Z]{3}$'),
    issued_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    CHECK (expires_at > issued_at),
    UNIQUE (id, fee_amount, fee_currency)
);
CREATE INDEX delivery_quotes_owner_idx ON delivery_quotes(customer_id, issued_at);

CREATE FUNCTION prevent_issued_quote_update() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Issued quotes are immutable; issue a replacement quote';
END;
$$;
CREATE TRIGGER delivery_quotes_immutable BEFORE UPDATE ON delivery_quotes
    FOR EACH ROW EXECUTE FUNCTION prevent_issued_quote_update();

CREATE TABLE parcel_confirmations (
    parcel_id BIGINT PRIMARY KEY REFERENCES parcels(id) ON DELETE RESTRICT,
    quote_id UUID NOT NULL UNIQUE,
    accepted_fee_amount NUMERIC NOT NULL,
    accepted_fee_currency VARCHAR(3) NOT NULL,
    recipient_name TEXT NOT NULL CHECK (btrim(recipient_name) <> ''),
    recipient_phone TEXT NOT NULL CHECK (btrim(recipient_phone) <> ''),
    confirmed_at TIMESTAMPTZ NOT NULL,
    FOREIGN KEY (quote_id, accepted_fee_amount, accepted_fee_currency)
        REFERENCES delivery_quotes(id, fee_amount, fee_currency) ON DELETE RESTRICT
);
CREATE FUNCTION prevent_confirmation_update() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Completed confirmations are immutable';
END;
$$;
CREATE TRIGGER parcel_confirmations_immutable BEFORE UPDATE ON parcel_confirmations
    FOR EACH ROW EXECUTE FUNCTION prevent_confirmation_update();

CREATE TABLE delivery_outbox (
    id UUID PRIMARY KEY,
    parcel_id BIGINT NOT NULL UNIQUE REFERENCES parcels(id) ON DELETE RESTRICT,
    tracking_number TEXT NOT NULL,
    receiver_name TEXT NOT NULL,
    receiver_address TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    published_at TIMESTAMPTZ,
    attempts INTEGER NOT NULL DEFAULT 0 CHECK (attempts >= 0)
);

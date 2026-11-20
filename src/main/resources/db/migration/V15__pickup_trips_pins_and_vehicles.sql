-- Member 10: pickup trips with live tracking, exact map pins and courier vehicle details.
-- Additive only: nothing existing is changed or removed.

-- Courier details shown to the customer during a pickup trip.
ALTER TABLE courier_profiles ADD COLUMN IF NOT EXISTS vehicle_type TEXT;
ALTER TABLE courier_profiles ADD COLUMN IF NOT EXISTS vehicle_number TEXT;
ALTER TABLE courier_profiles ADD COLUMN IF NOT EXISTS phone TEXT;

-- Exact pickup and drop-off locations the customer pinned on the map (optional; addresses still apply).
CREATE TABLE IF NOT EXISTS parcel_pins (
    parcel_id   BIGINT PRIMARY KEY REFERENCES parcels(id) ON DELETE CASCADE,
    pickup_lat  DOUBLE PRECISION CHECK (pickup_lat BETWEEN -90 AND 90),
    pickup_lng  DOUBLE PRECISION CHECK (pickup_lng BETWEEN -180 AND 180),
    dropoff_lat DOUBLE PRECISION CHECK (dropoff_lat BETWEEN -90 AND 90),
    dropoff_lng DOUBLE PRECISION CHECK (dropoff_lng BETWEEN -180 AND 180),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    CHECK ((pickup_lat IS NULL) = (pickup_lng IS NULL)),
    CHECK ((dropoff_lat IS NULL) = (dropoff_lng IS NULL))
);

-- A courier's trip to collect one parcel. The customer can track the courier only while a trip is
-- active (started, not ended) and the parcel has not been picked up yet.
-- delivery_id is courier_deliveries.id (that table is created by the courier module, so no foreign key).
CREATE TABLE IF NOT EXISTS pickup_trips (
    delivery_id BIGINT PRIMARY KEY,
    courier_id  BIGINT NOT NULL REFERENCES courier_profiles(id) ON DELETE CASCADE,
    started_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    ended_at    TIMESTAMPTZ
);
CREATE INDEX IF NOT EXISTS pickup_trips_courier_idx ON pickup_trips (courier_id) WHERE ended_at IS NULL;

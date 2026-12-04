-- Member 10: latest GPS position of each courier, used for live tracking on pickup and delivery days.
-- One row per courier (overwritten on every update); no location history is kept.
CREATE TABLE IF NOT EXISTS courier_live_locations (
    courier_id  BIGINT PRIMARY KEY REFERENCES courier_profiles(id) ON DELETE CASCADE,
    latitude    DOUBLE PRECISION NOT NULL CHECK (latitude BETWEEN -90 AND 90),
    longitude   DOUBLE PRECISION NOT NULL CHECK (longitude BETWEEN -180 AND 180),
    accuracy_m  DOUBLE PRECISION CHECK (accuracy_m IS NULL OR accuracy_m >= 0),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

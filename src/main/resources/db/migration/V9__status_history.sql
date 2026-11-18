-- Member 3 (Tracking, History & Receipt): append-only record of every parcel status change.
-- Writers (parcel creation, courier updates, cancellation) call StatusHistoryService in the same
-- transaction as the status update, so the timeline never disagrees with parcels.status.
CREATE TABLE status_history (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    parcel_id BIGINT NOT NULL REFERENCES parcels(id) ON DELETE RESTRICT,
    old_status TEXT,
    new_status TEXT NOT NULL,
    changed_by TEXT,
    note TEXT,
    changed_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT status_history_status_check CHECK (
        new_status IN ('CREATED','PENDING','PICKED_UP','IN_TRANSIT','OUT_FOR_DELIVERY','DELIVERED','FAILED','CANCELLED')
        AND (old_status IS NULL OR old_status IN
            ('CREATED','PENDING','PICKED_UP','IN_TRANSIT','OUT_FOR_DELIVERY','DELIVERED','FAILED','CANCELLED')))
);
CREATE INDEX status_history_parcel_idx ON status_history(parcel_id, changed_at, id);

CREATE FUNCTION prevent_status_history_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Status history is append-only';
END;
$$;
CREATE TRIGGER status_history_append_only BEFORE UPDATE OR DELETE ON status_history
    FOR EACH ROW EXECUTE FUNCTION prevent_status_history_change();

-- Existing parcels get one starting entry so every parcel has a timeline. Intermediate steps
-- that happened before this table existed are unknown and are not invented.
INSERT INTO status_history (parcel_id, old_status, new_status, changed_by, note, changed_at)
SELECT p.id, NULL, p.status, NULL, 'Backfilled from current status',
       COALESCE(p.created_at AT TIME ZONE 'UTC', now())
FROM parcels p;

-- A completed quote link must not be deleted to reset at-most-once creation.
DROP TRIGGER parcel_confirmations_immutable ON parcel_confirmations;
CREATE TRIGGER parcel_confirmations_immutable BEFORE UPDATE OR DELETE ON parcel_confirmations
    FOR EACH ROW EXECUTE FUNCTION prevent_confirmation_update();
CREATE INDEX delivery_outbox_pending_idx ON delivery_outbox(attempts,created_at,id) WHERE published_at IS NULL;

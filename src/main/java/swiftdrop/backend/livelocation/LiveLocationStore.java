package swiftdrop.backend.livelocation;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** JDBC access for pickup trips, courier locations, map pins and courier vehicle details. */
@Repository
@ConditionalOnProperty(name = "courier.enabled", havingValue = "true")
public class LiveLocationStore {

    public record Point(double lat, double lng) {}

    public record CourierStop(long deliveryId, long version, String trackingNumber, String status,
                              String senderName, String senderPhone, String pickupAddress, Point pickup,
                              String recipientName, String recipientPhone, String dropoffAddress, Point dropoff,
                              boolean tripActive, String customerId) {}

    public record CourierProfile(String name, String phone, String vehicleType, String vehicleNumber) {}

    public record CustomerView(long parcelId, String parcelStatus, String courierStatus, String pickupAddress,
                               Point pickup, boolean tripActive, Instant tripStartedAt,
                               CourierProfile courier, Double latitude, Double longitude, Double accuracyM,
                               Instant updatedAt) {}

    private static final String STOP_SELECT = """
            SELECT d.id, COALESCE(d.version, 0) AS version, p.tracking_number, d.status,
                   COALESCE(cu.full_name, m.business_name) AS sender_name, COALESCE(cu.phone, m.phone) AS sender_phone,
                   COALESCE(q.pickup_address, m.address) AS pickup_address,
                   pin.pickup_lat, pin.pickup_lng,
                   COALESCE(c.recipient_name, p.receiver_name) AS recipient_name, c.recipient_phone,
                   COALESCE(q.dropoff_address, p.receiver_address) AS dropoff_address,
                   pin.dropoff_lat, pin.dropoff_lng,
                   (t.delivery_id IS NOT NULL AND t.ended_at IS NULL) AS trip_active, q.customer_id
            FROM courier_deliveries d
            JOIN parcels p ON p.id = d.parcel_id
            LEFT JOIN parcel_confirmations c ON c.parcel_id = p.id
            LEFT JOIN delivery_quotes q ON q.id = c.quote_id
            LEFT JOIN users cu ON cu.id::text = q.customer_id
            LEFT JOIN parcel_pins pin ON pin.parcel_id = p.id
            LEFT JOIN pickup_trips t ON t.delivery_id = d.id
            LEFT JOIN merchant_orders mo ON mo.parcel_id = p.id
            LEFT JOIN merchants m ON m.id = mo.merchant_id
            """;

    private final JdbcTemplate jdbc;

    public LiveLocationStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Long> courierId(String userSubject) {
        return jdbc.queryForList("SELECT id FROM courier_profiles WHERE user_subject = ?", Long.class, userSubject)
                .stream().findFirst();
    }

    /** The courier's deliveries that are not finished yet. */
    public List<CourierStop> activeStops(long courierId) {
        return jdbc.query(STOP_SELECT + " WHERE d.courier_id = ? AND d.status NOT IN ('DELIVERED', 'FAILED') ORDER BY d.scheduled_date, d.id",
                (rs, row) -> new CourierStop(rs.getLong("id"), rs.getLong("version"), rs.getString("tracking_number"),
                        rs.getString("status"), rs.getString("sender_name"), rs.getString("sender_phone"),
                        rs.getString("pickup_address"), point(rs.getObject("pickup_lat", Double.class), rs.getObject("pickup_lng", Double.class)),
                        rs.getString("recipient_name"), rs.getString("recipient_phone"), rs.getString("dropoff_address"),
                        point(rs.getObject("dropoff_lat", Double.class), rs.getObject("dropoff_lng", Double.class)),
                        rs.getBoolean("trip_active"), rs.getString("customer_id")),
                courierId);
    }

    public Optional<CourierStop> stop(long courierId, long deliveryId) {
        return activeStops(courierId).stream().filter(s -> s.deliveryId() == deliveryId).findFirst();
    }

    /** Starts (or restarts) the pickup trip. Returns true if it was not already running. */
    public boolean startTrip(long courierId, long deliveryId) {
        int changed = jdbc.update("""
                INSERT INTO pickup_trips (delivery_id, courier_id, started_at, ended_at) VALUES (?, ?, now(), NULL)
                ON CONFLICT (delivery_id) DO UPDATE SET courier_id = EXCLUDED.courier_id, started_at = now(), ended_at = NULL
                WHERE pickup_trips.ended_at IS NOT NULL OR pickup_trips.courier_id <> EXCLUDED.courier_id
                """, deliveryId, courierId);
        return changed > 0;
    }

    public void endTrip(long courierId, long deliveryId) {
        jdbc.update("UPDATE pickup_trips SET ended_at = now() WHERE delivery_id = ? AND courier_id = ? AND ended_at IS NULL",
                deliveryId, courierId);
    }

    public void saveLocation(long courierId, double latitude, double longitude, Double accuracyM) {
        jdbc.update("""
                INSERT INTO courier_live_locations (courier_id, latitude, longitude, accuracy_m, updated_at)
                VALUES (?, ?, ?, ?, now())
                ON CONFLICT (courier_id) DO UPDATE SET latitude = EXCLUDED.latitude, longitude = EXCLUDED.longitude,
                    accuracy_m = EXCLUDED.accuracy_m, updated_at = EXCLUDED.updated_at
                """, courierId, latitude, longitude, accuracyM);
    }

    public void clearLocation(long courierId) {
        jdbc.update("DELETE FROM courier_live_locations WHERE courier_id = ?", courierId);
    }

    public CourierProfile profile(long courierId) {
        return jdbc.query("""
                SELECT u.full_name, COALESCE(cp.phone, u.phone) AS phone, cp.vehicle_type, cp.vehicle_number
                FROM courier_profiles cp LEFT JOIN users u ON u.id::text = cp.user_subject WHERE cp.id = ?
                """, (rs, row) -> new CourierProfile(rs.getString("full_name"), rs.getString("phone"),
                rs.getString("vehicle_type"), rs.getString("vehicle_number")), courierId)
                .stream().findFirst().orElse(new CourierProfile(null, null, null, null));
    }

    public void saveProfile(long courierId, String phone, String vehicleType, String vehicleNumber) {
        jdbc.update("UPDATE courier_profiles SET phone = ?, vehicle_type = ?, vehicle_number = ? WHERE id = ?",
                phone, vehicleType, vehicleNumber, courierId);
    }

    /** Parcel id of one of the customer's own parcels. */
    public Optional<Long> ownedParcelId(String customerId, String trackingNumber) {
        return jdbc.queryForList("""
                SELECT p.id FROM parcels p
                JOIN parcel_confirmations c ON c.parcel_id = p.id
                JOIN delivery_quotes q ON q.id = c.quote_id
                WHERE q.customer_id = ? AND p.tracking_number = ?
                """, Long.class, customerId, trackingNumber).stream().findFirst();
    }

    public void savePins(long parcelId, Point pickup, Point dropoff) {
        jdbc.update("""
                INSERT INTO parcel_pins (parcel_id, pickup_lat, pickup_lng, dropoff_lat, dropoff_lng, updated_at)
                VALUES (?, ?, ?, ?, ?, now())
                ON CONFLICT (parcel_id) DO UPDATE SET pickup_lat = EXCLUDED.pickup_lat, pickup_lng = EXCLUDED.pickup_lng,
                    dropoff_lat = EXCLUDED.dropoff_lat, dropoff_lng = EXCLUDED.dropoff_lng, updated_at = now()
                """, parcelId, pickup == null ? null : pickup.lat(), pickup == null ? null : pickup.lng(),
                dropoff == null ? null : dropoff.lat(), dropoff == null ? null : dropoff.lng());
    }

    /** One of the customer's own parcels with its pickup trip, courier details and latest position. */
    public Optional<CustomerView> customerView(String customerId, String trackingNumber) {
        return jdbc.query("""
                SELECT p.id AS parcel_id, p.status AS parcel_status, d.status AS courier_status, q.pickup_address,
                       pin.pickup_lat, pin.pickup_lng,
                       (t.delivery_id IS NOT NULL AND t.ended_at IS NULL) AS trip_active, t.started_at,
                       u.full_name, COALESCE(cp.phone, u.phone) AS courier_phone, cp.vehicle_type, cp.vehicle_number,
                       l.latitude, l.longitude, l.accuracy_m, l.updated_at
                FROM parcels p
                JOIN parcel_confirmations c ON c.parcel_id = p.id
                JOIN delivery_quotes q ON q.id = c.quote_id
                LEFT JOIN parcel_pins pin ON pin.parcel_id = p.id
                LEFT JOIN courier_deliveries d ON d.parcel_id = p.id
                LEFT JOIN pickup_trips t ON t.delivery_id = d.id
                LEFT JOIN courier_profiles cp ON cp.id = d.courier_id
                LEFT JOIN users u ON u.id::text = cp.user_subject
                LEFT JOIN courier_live_locations l ON l.courier_id = d.courier_id
                WHERE q.customer_id = ? AND p.tracking_number = ?
                ORDER BY d.id DESC NULLS LAST
                LIMIT 1
                """, (rs, row) -> new CustomerView(rs.getLong("parcel_id"), rs.getString("parcel_status"),
                rs.getString("courier_status"), rs.getString("pickup_address"),
                point(rs.getObject("pickup_lat", Double.class), rs.getObject("pickup_lng", Double.class)),
                rs.getBoolean("trip_active"), toInstant(rs.getTimestamp("started_at")),
                new CourierProfile(rs.getString("full_name"), rs.getString("courier_phone"),
                        rs.getString("vehicle_type"), rs.getString("vehicle_number")),
                rs.getObject("latitude", Double.class), rs.getObject("longitude", Double.class),
                rs.getObject("accuracy_m", Double.class), toInstant(rs.getTimestamp("updated_at"))),
                customerId, trackingNumber).stream().findFirst();
    }

    static Point point(Double lat, Double lng) {
        return lat == null || lng == null ? null : new Point(lat, lng);
    }

    private static Instant toInstant(Timestamp value) {
        return value == null ? null : value.toInstant();
    }
}

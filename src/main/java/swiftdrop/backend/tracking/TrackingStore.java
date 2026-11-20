package swiftdrop.backend.tracking;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Read-only queries for tracking. Ownership comes from delivery_quotes.customer_id (Member 2's tables).
 * The courier name comes from the dispatcher's assignment in courier_deliveries.
 */
public class TrackingStore {
    public record PublicParcel(long id, String trackingNumber, String status, Instant createdAt) {
        /** Older call sites (tests) that do not know the creation time. */
        public PublicParcel(long id, String trackingNumber, String status) {
            this(id, trackingNumber, status, null);
        }
    }

    public record OwnedParcel(long id, String trackingNumber, String status, Instant createdAt,
                              String pickupAddress, String dropoffAddress, String recipientName,
                              BigDecimal weightKg, BigDecimal feeAmount, String feeCurrency, String courierName) {
        /** Older call sites (tests) that do not know about the courier. */
        public OwnedParcel(long id, String trackingNumber, String status, Instant createdAt,
                           String pickupAddress, String dropoffAddress, String recipientName,
                           BigDecimal weightKg, BigDecimal feeAmount, String feeCurrency) {
            this(id, trackingNumber, status, createdAt, pickupAddress, dropoffAddress, recipientName,
                    weightKg, feeAmount, feeCurrency, null);
        }
    }

    public enum HistoryFilter {
        ALL, DELIVERED, IN_PROGRESS, FAILED;

        public static HistoryFilter parse(String value) {
            if (value == null || value.isBlank()) return ALL;
            return switch (value.trim().toLowerCase()) {
                case "all" -> ALL;
                case "delivered" -> DELIVERED;
                case "in_progress", "in-progress", "inprogress" -> IN_PROGRESS;
                case "failed" -> FAILED;
                default -> throw new IllegalArgumentException("Unknown history filter");
            };
        }
    }

    private static final String OWNED_SELECT = """
            SELECT p.id, p.tracking_number, p.status, c.confirmed_at, q.pickup_address, q.dropoff_address,
                   c.recipient_name, q.weight_kg, c.accepted_fee_amount, c.accepted_fee_currency,
                   (SELECT u.full_name
                      FROM courier_deliveries d
                      JOIN courier_profiles cp ON cp.id = d.courier_id
                      JOIN users u ON u.id::text = cp.user_subject
                     WHERE d.parcel_id = p.id
                     ORDER BY d.id DESC LIMIT 1) AS courier_name
            FROM parcels p
            JOIN parcel_confirmations c ON c.parcel_id = p.id
            JOIN delivery_quotes q ON q.id = c.quote_id
            WHERE q.customer_id = ?
            """;

    private static final RowMapper<OwnedParcel> OWNED = (rs, row) -> new OwnedParcel(
            rs.getLong("id"), rs.getString("tracking_number"), rs.getString("status"),
            toInstant(rs.getTimestamp("confirmed_at")), rs.getString("pickup_address"), rs.getString("dropoff_address"),
            rs.getString("recipient_name"), rs.getBigDecimal("weight_kg"), rs.getBigDecimal("accepted_fee_amount"),
            rs.getString("accepted_fee_currency"), rs.getString("courier_name"));

    private final JdbcTemplate jdbc;

    public TrackingStore(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public Optional<PublicParcel> findByTrackingNumber(String trackingNumber) {
        return jdbc.query("""
                        SELECT p.id, p.tracking_number, p.status,
                               COALESCE(c.confirmed_at, p.created_at AT TIME ZONE 'UTC') AS created_at
                        FROM parcels p
                        LEFT JOIN parcel_confirmations c ON c.parcel_id = p.id
                        WHERE p.tracking_number = ?
                        """,
                (rs, row) -> new PublicParcel(rs.getLong("id"), rs.getString("tracking_number"), rs.getString("status"),
                        toInstant(rs.getTimestamp("created_at"))),
                trackingNumber).stream().findFirst();
    }

    public Optional<OwnedParcel> findOwned(String customerId, String trackingNumber) {
        return jdbc.query(OWNED_SELECT + " AND p.tracking_number = ?", OWNED, customerId, trackingNumber)
                .stream().findFirst();
    }

    public List<OwnedParcel> listOwned(String customerId, HistoryFilter filter, int limit, int offset) {
        List<Object> args = new ArrayList<>(List.of(customerId));
        String where = switch (filter) {
            case ALL -> "";
            case DELIVERED -> " AND p.status = 'DELIVERED'";
            case FAILED -> " AND p.status = 'FAILED'";
            case IN_PROGRESS -> " AND p.status NOT IN ('DELIVERED','FAILED','CANCELLED')";
        };
        args.add(limit);
        args.add(offset);
        return jdbc.query(OWNED_SELECT + where + " ORDER BY c.confirmed_at DESC, p.id DESC LIMIT ? OFFSET ?",
                OWNED, args.toArray());
    }

    private static Instant toInstant(Timestamp value) { return value == null ? null : value.toInstant(); }
}

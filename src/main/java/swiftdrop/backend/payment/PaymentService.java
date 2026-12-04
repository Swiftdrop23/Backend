package swiftdrop.backend.payment;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import swiftdrop.backend.courier.PickupPaymentGuard;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

@Service
public class PaymentService implements PickupPaymentGuard {

    public enum Method { CASH, ONLINE }

    public record DuePayment(long paymentId, long parcelId, String trackingNumber, String kind, String method,
                             BigDecimal amount, String currency, String status) {}

    public record Collection(long paymentId, String trackingNumber, String kind, String payer,
                             BigDecimal amount, Instant collectedAt) {}

    public record Handover(long id, BigDecimal amount, String receivedBy, Instant receivedAt) {}

    public record CourierCash(BigDecimal cashInHand, BigDecimal collectedToday, BigDecimal handedOverToday,
                              List<Collection> inHand, List<Handover> handovers) {}

    public record CourierCashRow(long courierId, String name, int collections, BigDecimal cashInHand,
                                 Instant lastHandoverAt) {}

    public record DispatcherCash(BigDecimal cashWithCouriers, BigDecimal receivedToday, List<CourierCashRow> couriers) {}

    public record Receipt(long remittanceId, long courierId, BigDecimal amount, Instant receivedAt) {}

    private static final String COLOMBO_TODAY = "(now() AT TIME ZONE 'Asia/Colombo')::date";

    private static final String DUE_SELECT = """
            SELECT p.id, p.parcel_id, x.tracking_number, p.kind, p.method, p.amount, p.currency, p.status
            FROM payments p JOIN parcels x ON x.id = p.parcel_id
            """;

    private static final RowMapper<DuePayment> DUE = (rs, row) -> new DuePayment(
            rs.getLong("id"), rs.getLong("parcel_id"), rs.getString("tracking_number"), rs.getString("kind"),
            rs.getString("method"), rs.getBigDecimal("amount"), rs.getString("currency"), rs.getString("status"));

    private final JdbcTemplate jdbc;

    public PaymentService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** CASH when empty; null when the value is not a known method. */
    public static Method parseMethod(String value) {
        if (value == null || value.isBlank()) return Method.CASH;
        try {
            return Method.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    // customer

    /** Records how the delivery fee of a confirmed delivery will be paid. Calling it again changes nothing. */
    @Transactional
    public void recordDeliveryFee(long parcelId, Method method) {
        jdbc.update("""
                INSERT INTO payments (parcel_id, kind, method, amount, currency)
                SELECT c.parcel_id, 'DELIVERY_FEE', ?, c.accepted_fee_amount, c.accepted_fee_currency
                FROM parcel_confirmations c WHERE c.parcel_id = ?
                ON CONFLICT (parcel_id, kind) DO NOTHING
                """, method.name(), parcelId);
    }

    // courier

    @Override
    @Transactional(readOnly = true)
    public Optional<String> blockPickup(long parcelId) {
        return jdbc.query(DUE_SELECT + " WHERE p.parcel_id = ? AND p.kind = 'DELIVERY_FEE' AND p.status = 'PENDING'", DUE, parcelId)
                .stream().findFirst()
                .map(due -> "ONLINE".equals(due.method())
                        ? "The online payment for this parcel is not complete yet."
                        : "Collect " + money(due) + " in cash and confirm it before pickup.");
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<String> blockDelivery(long parcelId) {
        return jdbc.query(DUE_SELECT + " WHERE p.parcel_id = ? AND p.kind = 'COD' AND p.status = 'PENDING'", DUE, parcelId)
                .stream().findFirst()
                .map(due -> "Collect " + money(due) + " cash on delivery from the shopper and confirm it before marking delivered.");
    }

    @Transactional(readOnly = true)
    public long courierId(String userSubject) {
        return jdbc.query("SELECT id FROM courier_profiles WHERE user_subject = ?", (rs, row) -> rs.getLong(1), userSubject)
                .stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Courier profile not found."));
    }

    /** Payments of the parcels this courier still has to pick up or deliver. */
    @Transactional(readOnly = true)
    public List<DuePayment> due(long courierId) {
        return jdbc.query(DUE_SELECT + """
                 JOIN courier_deliveries d ON d.parcel_id = p.parcel_id
                WHERE d.courier_id = ? AND d.completed_at IS NULL
                ORDER BY p.id
                """, DUE, courierId);
    }

    /** The courier confirms the cash is in hand. Repeating the call for the same payment is harmless. */
    @Transactional
    public DuePayment collect(long courierId, long paymentId) {
        jdbc.update("""
                UPDATE payments SET status = 'COLLECTED', collected_by = ?, collected_at = now()
                WHERE id = ? AND method = 'CASH' AND status = 'PENDING'
                  AND parcel_id IN (SELECT parcel_id FROM courier_deliveries WHERE courier_id = ?)
                  AND (kind <> 'COD' OR parcel_id IN (SELECT parcel_id FROM courier_deliveries
                  WHERE courier_id = ? AND status = 'OUT_FOR_DELIVERY'))
                """, courierId, paymentId, courierId, courierId);
        record State(DuePayment payment, Long collectedBy) {}
        State state = jdbc.query("""
                SELECT p.id, p.parcel_id, x.tracking_number, p.kind, p.method, p.amount, p.currency, p.status, p.collected_by
                FROM payments p JOIN parcels x ON x.id = p.parcel_id
                WHERE p.id = ? AND p.parcel_id IN (SELECT parcel_id FROM courier_deliveries WHERE courier_id = ?)
                """, (rs, row) -> new State(DUE.mapRow(rs, row), rs.getObject("collected_by", Long.class)),
                paymentId, courierId)
                .stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Payment not found."));
        if (!"COLLECTED".equals(state.payment().status()) || !Long.valueOf(courierId).equals(state.collectedBy())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This payment can't be collected now. Cash on delivery is collected only when the parcel is out for delivery.");
        }
        return state.payment();
    }

    @Transactional(readOnly = true)
    public CourierCash courierCash(long courierId) {
        List<Collection> inHand = jdbc.query("""
                SELECT p.id, x.tracking_number, p.kind, p.amount, p.collected_at,
                       CASE WHEN p.kind = 'COD' THEN x.receiver_name ELSE x.sender_name END AS payer
                FROM payments p JOIN parcels x ON x.id = p.parcel_id
                WHERE p.collected_by = ? AND p.status = 'COLLECTED' AND p.remittance_id IS NULL
                ORDER BY p.collected_at, p.id
                """, (rs, row) -> new Collection(rs.getLong("id"), rs.getString("tracking_number"), rs.getString("kind"),
                rs.getString("payer"), rs.getBigDecimal("amount"), instant(rs.getTimestamp("collected_at"))), courierId);
        BigDecimal cashInHand = inHand.stream().map(Collection::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal collectedToday = sum("""
                SELECT COALESCE(SUM(amount), 0) FROM payments
                WHERE collected_by = ? AND (collected_at AT TIME ZONE 'Asia/Colombo')::date = """ + COLOMBO_TODAY, courierId);
        BigDecimal handedOverToday = sum("""
                SELECT COALESCE(SUM(amount), 0) FROM courier_remittances
                WHERE courier_id = ? AND (received_at AT TIME ZONE 'Asia/Colombo')::date = """ + COLOMBO_TODAY, courierId);
        List<Handover> handovers = jdbc.query("""
                SELECT r.id, r.amount, r.received_at, COALESCE(u.full_name, r.received_by) AS received_by
                FROM courier_remittances r LEFT JOIN users u ON u.id::text = r.received_by
                WHERE r.courier_id = ? ORDER BY r.received_at DESC LIMIT 10
                """, (rs, row) -> new Handover(rs.getLong("id"), rs.getBigDecimal("amount"), rs.getString("received_by"),
                instant(rs.getTimestamp("received_at"))), courierId);
        return new CourierCash(cashInHand, collectedToday, handedOverToday, inHand, handovers);
    }

    // ------------------------------------------------------------------ dispatcher

    @Transactional(readOnly = true)
    public DispatcherCash dispatcherCash() {
        List<CourierCashRow> couriers = jdbc.query("""
                SELECT c.id, COALESCE(u.full_name, c.user_subject) AS name,
                       COUNT(p.id) AS collections, COALESCE(SUM(p.amount), 0) AS cash,
                       (SELECT MAX(r.received_at) FROM courier_remittances r WHERE r.courier_id = c.id) AS last_handover
                FROM courier_profiles c
                LEFT JOIN users u ON u.id::text = c.user_subject
                LEFT JOIN payments p ON p.collected_by = c.id AND p.status = 'COLLECTED' AND p.remittance_id IS NULL
                GROUP BY c.id, u.full_name, c.user_subject
                ORDER BY cash DESC, name
                """, (rs, row) -> new CourierCashRow(rs.getLong("id"), rs.getString("name"), rs.getInt("collections"),
                rs.getBigDecimal("cash"), instant(rs.getTimestamp("last_handover"))));
        BigDecimal withCouriers = couriers.stream().map(CourierCashRow::cashInHand).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal receivedToday = jdbc.queryForObject("""
                SELECT COALESCE(SUM(amount), 0) FROM courier_remittances
                WHERE (received_at AT TIME ZONE 'Asia/Colombo')::date = """ + COLOMBO_TODAY, BigDecimal.class);
        return new DispatcherCash(withCouriers, receivedToday, couriers);
    }

    /**
     * A dispatcher receives all the cash a courier holds. {@code expectedAmount} is the amount the dispatcher saw
     * and counted: if the courier collected more in the meantime, nothing is recorded and the dispatcher recounts.
     */
    @Transactional
    public Receipt receive(long courierId, BigDecimal expectedAmount, String receivedBy) {
        List<BigDecimal> amounts = jdbc.query("""
                SELECT amount FROM payments
                WHERE collected_by = ? AND status = 'COLLECTED' AND remittance_id IS NULL
                FOR UPDATE
                """, (rs, row) -> rs.getBigDecimal("amount"), courierId);
        if (amounts.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This courier has no cash to hand over.");
        }
        BigDecimal total = amounts.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        if (expectedAmount == null || total.compareTo(expectedAmount) != 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The amount has changed. Refresh and count the cash again.");
        }
        Long remittanceId = jdbc.queryForObject("""
                INSERT INTO courier_remittances (courier_id, amount, received_by) VALUES (?, ?, ?) RETURNING id
                """, Long.class, courierId, total, receivedBy);
        jdbc.update("""
                UPDATE payments SET remittance_id = ?
                WHERE collected_by = ? AND status = 'COLLECTED' AND remittance_id IS NULL
                """, remittanceId, courierId);
        return new Receipt(remittanceId, courierId, total, Instant.now());
    }

    // ------------------------------------------------------------------ helpers

    private BigDecimal sum(String sql, long courierId) {
        BigDecimal value = jdbc.queryForObject(sql, BigDecimal.class, courierId);
        return value == null ? BigDecimal.ZERO : value;
    }

    private static Instant instant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }

    private static String money(DuePayment due) {
        return due.currency() + " " + String.format(Locale.ENGLISH, "%,.2f", due.amount());
    }
}

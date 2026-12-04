package swiftdrop.backend.payment;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

/**
 * Payments, part 3: cash on delivery (COD) for merchant orders, and settling with merchants.
 *
 * <p>When a merchant books a delivery, the order gets SwiftDrop's delivery fee and, if the shopper pays on delivery,
 * a COD payment the courier collects at the door. An order is ready to settle once it is delivered and its COD cash
 * (if any) reached the office. The payout is the COD collected minus the delivery fees; when it is negative the
 * merchant owes SwiftDrop.
 */
@Service
public class MerchantSettlementService {

    /** A delivered order that is ready to settle. */
    public record ReadyOrder(long orderId, String trackingNumber, String externalReference, String recipientName,
                             BigDecimal codAmount, BigDecimal deliveryFee) {}

    public record Settlement(long id, int orders, BigDecimal codTotal, BigDecimal feeTotal, BigDecimal payout,
                             Instant settledAt) {}

    /** What the merchant sees: orders ready to settle, orders still waiting for cash, and past settlements. */
    public record MerchantView(BigDecimal codTotal, BigDecimal feeTotal, BigDecimal payout, List<ReadyOrder> ready,
                               int waitingForCash, List<Settlement> history) {}

    /** One merchant's row on the admin page. */
    public record MerchantRow(long merchantId, String businessName, int orders, BigDecimal codTotal,
                              BigDecimal feeTotal, BigDecimal payout, Instant lastSettledAt) {}

    public record AdminView(BigDecimal payoutTotal, List<MerchantRow> merchants) {}

    /** Orders of one merchant that are delivered, not settled, and whose COD cash (if any) is at the office. */
    private static final String READY = """
            FROM merchant_orders mo
            JOIN parcels x ON x.id = mo.parcel_id
            LEFT JOIN payments cod ON cod.parcel_id = mo.parcel_id AND cod.kind = 'COD'
            WHERE mo.settlement_id IS NULL AND mo.delivery_fee IS NOT NULL AND x.status = 'DELIVERED'
              AND (cod.id IS NULL OR cod.remittance_id IS NOT NULL)
            """;

    private static final RowMapper<ReadyOrder> READY_ROW = (rs, row) -> new ReadyOrder(
            rs.getLong("id"), rs.getString("tracking_number"), rs.getString("external_reference"),
            rs.getString("recipient_name"), rs.getBigDecimal("cod_amount"), rs.getBigDecimal("delivery_fee"));

    private final JdbcTemplate jdbc;
    private final BigDecimal merchantFee;

    public MerchantSettlementService(JdbcTemplate jdbc,
                                     @Value("${swiftdrop.merchant.delivery-fee:400.00}") BigDecimal merchantFee) {
        this.jdbc = jdbc;
        this.merchantFee = merchantFee;
    }

    // ------------------------------------------------------------------ booking

    /** Called when a merchant books an order: fixes the delivery fee and creates the COD payment, if any. */
    @Transactional
    public void recordBooking(long orderId, long parcelId) {
        jdbc.update("UPDATE merchant_orders SET delivery_fee = COALESCE(delivery_fee, ?) WHERE id = ?", merchantFee, orderId);
        jdbc.update("""
                INSERT INTO payments (parcel_id, kind, method, amount, currency)
                SELECT ?, 'COD', 'CASH', mo.cod_amount, 'LKR' FROM merchant_orders mo
                WHERE mo.id = ? AND mo.cod_amount IS NOT NULL
                ON CONFLICT (parcel_id, kind) DO NOTHING
                """, parcelId, orderId);
    }

    // ------------------------------------------------------------------ merchant

    @Transactional(readOnly = true)
    public MerchantView forMerchant(long merchantId) {
        List<ReadyOrder> ready = jdbc.query("""
                SELECT mo.id, mo.tracking_number, mo.external_reference, mo.recipient_name, mo.cod_amount, mo.delivery_fee
                """ + READY + " AND mo.merchant_id = ? ORDER BY mo.id", READY_ROW, merchantId);
        BigDecimal cod = ready.stream().map(o -> nz(o.codAmount())).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal fees = ready.stream().map(ReadyOrder::deliveryFee).reduce(BigDecimal.ZERO, BigDecimal::add);
        Integer waiting = jdbc.queryForObject("""
                SELECT COUNT(*) FROM merchant_orders mo
                JOIN parcels x ON x.id = mo.parcel_id
                JOIN payments cod ON cod.parcel_id = mo.parcel_id AND cod.kind = 'COD'
                WHERE mo.merchant_id = ? AND mo.settlement_id IS NULL AND x.status = 'DELIVERED'
                  AND cod.remittance_id IS NULL
                """, Integer.class, merchantId);
        List<Settlement> history = jdbc.query("""
                SELECT id, orders, cod_total, fee_total, payout, settled_at FROM merchant_settlements
                WHERE merchant_id = ? ORDER BY settled_at DESC LIMIT 20
                """, (rs, row) -> new Settlement(rs.getLong("id"), rs.getInt("orders"), rs.getBigDecimal("cod_total"),
                rs.getBigDecimal("fee_total"), rs.getBigDecimal("payout"), instant(rs.getTimestamp("settled_at"))), merchantId);
        return new MerchantView(cod, fees, cod.subtract(fees), ready, waiting == null ? 0 : waiting, history);
    }

    // ------------------------------------------------------------------ admin

    @Transactional(readOnly = true)
    public AdminView forAdmin() {
        List<MerchantRow> rows = jdbc.query("""
                SELECT m.id, m.business_name,
                       COUNT(r.id) AS orders,
                       COALESCE(SUM(r.cod_amount), 0) AS cod_total,
                       COALESCE(SUM(r.delivery_fee), 0) AS fee_total,
                       (SELECT MAX(s.settled_at) FROM merchant_settlements s WHERE s.merchant_id = m.id) AS last_settled
                FROM merchants m
                LEFT JOIN (SELECT mo.id, mo.merchant_id, mo.cod_amount, mo.delivery_fee
                """ + READY + """
                ) r ON r.merchant_id = m.id
                GROUP BY m.id, m.business_name
                ORDER BY COUNT(r.id) DESC, m.business_name
                """, (rs, row) -> {
            BigDecimal cod = rs.getBigDecimal("cod_total");
            BigDecimal fees = rs.getBigDecimal("fee_total");
            return new MerchantRow(rs.getLong("id"), rs.getString("business_name"), rs.getInt("orders"),
                    cod, fees, cod.subtract(fees), instant(rs.getTimestamp("last_settled")));
        });
        BigDecimal total = rows.stream().map(MerchantRow::payout).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new AdminView(total, rows);
    }

    /**
     * Settles every ready order of a merchant. {@code expectedPayout} is the amount the admin saw: if more orders
     * became ready in the meantime, nothing is recorded and the admin reviews again.
     */
    @Transactional
    public Settlement settle(long merchantId, BigDecimal expectedPayout, String settledBy) {
        List<ReadyOrder> ready = jdbc.query("""
                SELECT mo.id, mo.tracking_number, mo.external_reference, mo.recipient_name, mo.cod_amount, mo.delivery_fee
                """ + READY + " AND mo.merchant_id = ? ORDER BY mo.id FOR UPDATE OF mo", READY_ROW, merchantId);
        if (ready.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This merchant has no delivered orders to settle.");
        }
        BigDecimal cod = ready.stream().map(o -> nz(o.codAmount())).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal fees = ready.stream().map(ReadyOrder::deliveryFee).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal payout = cod.subtract(fees);
        if (expectedPayout == null || payout.compareTo(expectedPayout) != 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The amount has changed. Refresh and review it again.");
        }
        Long id = jdbc.queryForObject("""
                INSERT INTO merchant_settlements (merchant_id, orders, cod_total, fee_total, payout, settled_by)
                VALUES (?, ?, ?, ?, ?, ?) RETURNING id
                """, Long.class, merchantId, ready.size(), cod, fees, payout, settledBy);
        List<Long> ids = ready.stream().map(ReadyOrder::orderId).toList();
        for (Long orderId : ids) {
            jdbc.update("UPDATE merchant_orders SET settlement_id = ? WHERE id = ?", id, orderId);
        }
        return new Settlement(id, ready.size(), cod, fees, payout, Instant.now());
    }

    // ------------------------------------------------------------------ helpers

    private static BigDecimal nz(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    private static Instant instant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}

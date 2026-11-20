package swiftdrop.backend.courier;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import static swiftdrop.backend.courier.CourierModels.*;

@Repository
@ConditionalOnProperty(name = "courier.enabled", havingValue = "true")
public class CourierRepository {
    private final JdbcTemplate jdbc;
    public CourierRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }
    private static final String SELECT = """
            SELECT d.*, c.user_subject, p.tracking_number, p.receiver_name, p.receiver_address
            FROM courier_deliveries d JOIN courier_profiles c ON c.id=d.courier_id
            JOIN parcels p ON p.id=d.parcel_id
            """;
    private static final RowMapper<Delivery> MAP = (rs, row) -> new Delivery(
            rs.getLong("id"), rs.getLong("parcel_id"), rs.getString("user_subject"),
            rs.getString("tracking_number"), rs.getString("receiver_name"), rs.getString("receiver_address"),
            rs.getString("receiver_phone"), rs.getObject("weight_kg", Double.class), rs.getString("instructions"),
            rs.getDate("scheduled_date").toLocalDate(), CourierStatus.valueOf(rs.getString("status")),
            rs.getString("recipient_name"), rs.getString("failure_reason"), rs.getString("note"),
            rs.getObject("proof_id", UUID.class), rs.getTimestamp("completed_at") == null ? null : rs.getTimestamp("completed_at").toInstant(), rs.getLong("version"));

    public List<Delivery> list(String subject, LocalDate date) {
        return jdbc.query(SELECT + " WHERE c.user_subject=? AND (d.scheduled_date=? OR (d.completed_at AT TIME ZONE 'Asia/Colombo')::date=?"
                + " OR (d.completed_at IS NULL AND d.scheduled_date < (now() AT TIME ZONE 'Asia/Colombo')::date)) ORDER BY d.id", MAP, subject, date, date);
    }
    public Delivery get(String subject, long id, boolean lock) {
        return jdbc.query(SELECT + " WHERE c.user_subject=? AND d.id=?" + (lock ? " FOR UPDATE OF d" : ""), MAP, subject, id)
                .stream().findFirst().orElseThrow(CourierException::missing);
    }
    public boolean ownsProof(long deliveryId, UUID proofId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM courier_proofs WHERE id=? AND delivery_id=?)", Boolean.class, proofId, deliveryId));
    }
    public void addProof(long deliveryId, Proof proof) {
        // One replaceable draft proof per delivery avoids unbounded orphan uploads.
        jdbc.update("DELETE FROM courier_proofs WHERE delivery_id=?", deliveryId);
        jdbc.update("INSERT INTO courier_proofs(id,delivery_id,content_type,content) VALUES (?,?,?,?)", proof.id(), deliveryId, proof.contentType(), proof.content());
    }
    public Proof proof(long deliveryId, UUID proofId) {
        return jdbc.query("SELECT id,content_type,content FROM courier_proofs WHERE id=? AND delivery_id=?",
                (rs, row) -> new Proof(rs.getObject("id", UUID.class), rs.getString("content_type"), rs.getBytes("content")), proofId, deliveryId)
                .stream().findFirst().orElseThrow(CourierException::missing);
    }
    public void save(Delivery current, StatusUpdate update, Instant now) {
        jdbc.update("""
                UPDATE courier_deliveries SET status=?,recipient_name=?,failure_reason=?,note=?,proof_id=?,
                completed_at=?,version=version+1 WHERE id=?
                """, update.status().name(), update.status() == CourierStatus.DELIVERED ? trim(update.recipientName()) : null,
                update.status() == CourierStatus.FAILED ? update.failureReason() : null, trim(update.note()),
                update.status() == CourierStatus.DELIVERED ? update.proofId() : null,
                update.status().complete() ? Timestamp.from(now) : null, current.id());
        jdbc.update("""
                INSERT INTO courier_status_history(delivery_id,previous_status,status,changed_by,note,changed_at)
                VALUES (?,?,?,?,?,?)
                """, current.id(), current.status().name(), update.status().name(), current.courierSubject(), trim(update.note()), Timestamp.from(now));
    }
    private static String trim(String value) { return value == null || value.isBlank() ? null : value.trim(); }
}

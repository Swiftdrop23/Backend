package swiftdrop.backend.tracking;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import swiftdrop.backend.tracking.live.ParcelStatusChanged;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * The only writer of status_history. Other modules call {@link #record} inside the same transaction
 * that changes parcels.status (parcel creation, courier status updates, cancellation).
 */
public class StatusHistoryService {
    static final Set<String> KNOWN_STATUSES = Set.of(
            "CREATED", "PENDING", "PICKED_UP", "IN_TRANSIT", "OUT_FOR_DELIVERY", "DELIVERED", "FAILED", "CANCELLED");

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final ApplicationEventPublisher events;

    public StatusHistoryService(JdbcTemplate jdbc, Clock clock, ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.events = events;
    }

    /**
     * Saves the change and announces it. Live tracking pushes it to open browsers after the transaction commits.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(long parcelId, String trackingNumber, String oldStatus, String newStatus, String changedBy, String note) {
        Objects.requireNonNull(newStatus, "New status is required");
        Objects.requireNonNull(trackingNumber, "Tracking number is required");
        if (!KNOWN_STATUSES.contains(newStatus) || (oldStatus != null && !KNOWN_STATUSES.contains(oldStatus))) {
            throw new IllegalArgumentException("Unknown parcel status");
        }
        Instant now = clock.instant();
        jdbc.update("INSERT INTO status_history (parcel_id, old_status, new_status, changed_by, note, changed_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?)",
                parcelId, oldStatus, newStatus, changedBy, note, Timestamp.from(now));
        events.publishEvent(new ParcelStatusChanged(UUID.randomUUID(), parcelId, trackingNumber, oldStatus, newStatus,
                changedBy, now));
    }

    public List<StatusHistoryEntry> findForParcel(long parcelId) {
        return jdbc.query("SELECT old_status, new_status, changed_by, note, changed_at FROM status_history "
                        + "WHERE parcel_id = ? ORDER BY changed_at, id",
                (rs, row) -> new StatusHistoryEntry(rs.getString("old_status"), rs.getString("new_status"),
                        rs.getString("changed_by"), rs.getString("note"), rs.getTimestamp("changed_at").toInstant()),
                parcelId);
    }
}

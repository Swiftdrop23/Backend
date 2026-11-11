package swiftdrop.backend.tracking.live;

import java.time.Instant;
import java.util.UUID;

/**
 * The team's one domain event (report section 4.3). Published in-process after a status change commits,
 * and, once Member 9's publisher exists, received from RabbitMQ with routing key parcel.status.changed.
 * Carries no addresses or phone numbers. Unknown JSON fields from the broker are ignored.
 */
public record ParcelStatusChanged(UUID eventId, Long parcelId, String trackingNo, String oldStatus, String newStatus,
                                  String changedBy, Instant timestamp) {}

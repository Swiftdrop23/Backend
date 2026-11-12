package swiftdrop.backend.courier;

import jakarta.validation.constraints.*;
import java.time.*;
import java.util.UUID;

public final class CourierModels {
    private CourierModels() {}

    public record Delivery(long id, long parcelId, String courierSubject, String trackingNumber,
                           String receiverName, String receiverAddress, String receiverPhone,
                           Double weightKg, String instructions, LocalDate scheduledDate,
                           CourierStatus status, String recipientName, String failureReason,
                           String note, UUID proofId, Instant completedAt, long version) {}

    public record StatusUpdate(@NotNull CourierStatus status, @NotNull @PositiveOrZero Long version,
                               @Size(max = 120) String recipientName, @Size(max = 1000) String note,
                               @Size(max = 100) String failureReason, UUID proofId) {}

    public record Proof(UUID id, String contentType, byte[] content) {}

    // Integration event for Members 3 and 9. Consumers must use AFTER_COMMIT.
    // A durable broker/outbox adapter belongs to the shared events integration.
    public record StatusChanged(long deliveryId, long parcelId, String trackingNumber,
                                CourierStatus previousStatus, CourierStatus status,
                                String courierSubject, Instant occurredAt) {}
}

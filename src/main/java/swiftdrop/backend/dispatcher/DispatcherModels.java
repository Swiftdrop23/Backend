package swiftdrop.backend.dispatcher;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;

public final class DispatcherModels {
    private DispatcherModels() {}

    public record AssignParcelRequest(
            Long parcelId,
            Long courierId,
            String reason
    ) {}

    public record UnassignedParcelDto(
            Long id,
            String trackingNumber,
            String senderName,
            String receiverName,
            String receiverAddress,
            String routeSummary,
            String weightLabel,
            String zoneLabel,
            String status,
            LocalDateTime createdAt
    ) {}

    public record CourierWorkloadDto(
            Long courierId,
            String courierName,
            int activeCount,
            int maxCapacity,
            int pickedUpCount,
            int inTransitCount,
            int outForDeliveryCount,
            int deliveredTodayCount,
            int failedTodayCount
    ) {}

    public record AssignedParcelItemDto(
            Long assignmentId,
            Long parcelId,
            String trackingNumber,
            String receiverAddress,
            String routeSummary,
            String status,
            OffsetDateTime assignedAt
    ) {}

    public record CourierDetailDto(
            Long courierId,
            String courierName,
            int activeCount,
            int deliveredTodayCount,
            int failedTodayCount,
            List<AssignedParcelItemDto> parcels
    ) {}

    public record DispatcherParcelDto(
            Long id,
            String trackingNumber,
            String senderName,
            String receiverName,
            String receiverAddress,
            String routeSummary,
            String status,
            Long assignedCourierId,
            String assignedCourierName,
            LocalDateTime createdAt
    ) {}

    public record AssignmentResponse(
            Long assignmentId,
            Long parcelId,
            String trackingNumber,
            Long courierId,
            String courierName,
            OffsetDateTime assignedAt,
            boolean reassigned
    ) {}
}
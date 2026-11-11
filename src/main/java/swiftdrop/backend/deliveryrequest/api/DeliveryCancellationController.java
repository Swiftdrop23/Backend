package swiftdrop.backend.deliveryrequest.api;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;
import swiftdrop.backend.deliveryrequest.*;

@RestController
@Profile("!worker")
@RequestMapping("/api/v1/customer/deliveries")
public final class DeliveryCancellationController {
    private final DeliveryAccess access;
    private final DeliveryCancellationService service;

    public DeliveryCancellationController(DeliveryAccess access, DeliveryCancellationService service) {
        this.access = access;
        this.service = service;
    }

    public record CancellationRequest(String trackingNumber) {}
    public record CancellationResponse(String trackingNumber, String status) {}

    @PostMapping("/cancel")
    public CancellationResponse cancel(@RequestBody CancellationRequest request) {
        access.customer();
        access.requirePersistence();
        return switch (service.cancel(request.trackingNumber())) {
            case DeliveryCancellationResult.Cancelled cancelled -> new CancellationResponse(cancelled.trackingNumber(), "CANCELLED");
            case DeliveryCancellationResult.NotFound ignored -> throw new DeliveryApiException(404, "DELIVERY_NOT_FOUND", "Delivery not found.");
            case DeliveryCancellationResult.NotCancellable ignored -> throw new DeliveryApiException(409, "DELIVERY_NOT_CANCELLABLE",
                    "This delivery cannot be cancelled because it has reached pickup or a later state.");
            case DeliveryCancellationResult.Invalid ignored -> throw new DeliveryApiException(422, "VALIDATION_FAILED", "Tracking number is required.");
            case DeliveryCancellationResult.Unauthenticated ignored -> throw new DeliveryApiException(401, "UNAUTHENTICATED", "Sign in again.");
            case DeliveryCancellationResult.Unavailable ignored -> throw new DeliveryApiException(503, "AUTHENTICATION_UNAVAILABLE", "Customer authentication is not connected yet.");
        };
    }
}

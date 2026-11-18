package swiftdrop.backend.merchant;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/merchant/orders")
public class MerchantOrderController {

    public record CreateOrderRequest(
            @Size(max = 100) String externalReference,
            @NotBlank String recipientName,
            @NotBlank String dropoffAddress,
            @NotNull @Positive Double weightKg) {}

    public record OrderEvent(String status, Instant at) {}

    public record OrderView(Long id, String externalReference, String trackingNumber,
                            String recipientName, String dropoffAddress, Double weightKg,
                            String status, Long parcelId, Instant createdAt,
                            List<OrderEvent> events) {}

    private final MerchantOrderRepository orders;

    public MerchantOrderController(MerchantOrderRepository orders) {
        this.orders = orders;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public OrderView create(
            @RequestAttribute(MerchantAuthFilter.MERCHANT_ID_ATTR) Long merchantId,
            @Valid @RequestBody CreateOrderRequest request) {

        MerchantOrder order = new MerchantOrder();
        order.setMerchantId(merchantId);
        order.setExternalReference(request.externalReference());
        order.setRecipientName(request.recipientName());
        order.setDropoffAddress(request.dropoffAddress());
        order.setWeightKg(request.weightKg());
        order.setTrackingNumber("SD-" + UUID.randomUUID().toString().replace("-", "")
                .substring(0, 10).toUpperCase());
        // TODO: Member 2 ge parcel service eka call karala parcelId set karanna
        orders.save(order);
        return toView(order);
    }

    @GetMapping
    public List<OrderView> list(
            @RequestAttribute(MerchantAuthFilter.MERCHANT_ID_ATTR) Long merchantId) {
        return orders.findByMerchantIdOrderByCreatedAtDesc(merchantId).stream()
                .map(MerchantOrderController::toView)
                .toList();
    }

    @GetMapping("/{id}")
    public OrderView get(
            @RequestAttribute(MerchantAuthFilter.MERCHANT_ID_ATTR) Long merchantId,
            @PathVariable Long id) {
        return orders.findByIdAndMerchantId(id, merchantId)
                .map(MerchantOrderController::toView)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found"));
    }

    public static OrderView toView(MerchantOrder o) {
        return new OrderView(o.getId(), o.getExternalReference(), o.getTrackingNumber(),
                o.getRecipientName(), o.getDropoffAddress(), o.getWeightKg(),
                o.getStatus(), o.getParcelId(), o.getCreatedAt(), List.of());
    }
}
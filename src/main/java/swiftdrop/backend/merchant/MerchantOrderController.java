package swiftdrop.backend.merchant;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/merchant/orders")
public class MerchantOrderController {

    public record CreateOrderRequest(
            @Size(max = 100) String externalReference,
            @NotBlank String recipientName,
            @NotBlank String dropoffAddress,
            @NotNull @Positive Double weightKg,
            @Email @Size(max = 254) String recipientEmail,
            @Size(max = 40) String recipientPhone,
            @Positive @Digits(integer = 10, fraction = 2) BigDecimal codAmount) {

        /** Orders without shopper contact details (older integrations). */
        public CreateOrderRequest(String externalReference, String recipientName, String dropoffAddress, Double weightKg) {
            this(externalReference, recipientName, dropoffAddress, weightKg, null, null, null);
        }

        /** Orders the shopper already paid for (no cash on delivery). */
        public CreateOrderRequest(String externalReference, String recipientName, String dropoffAddress, Double weightKg,
                                  String recipientEmail, String recipientPhone) {
            this(externalReference, recipientName, dropoffAddress, weightKg, recipientEmail, recipientPhone, null);
        }
    }

    public record OrderEvent(String status, Instant at) {}

    public record OrderView(Long id, String externalReference, String trackingNumber,
                            String recipientName, String dropoffAddress, Double weightKg,
                            String status, Long parcelId, Instant createdAt,
                            List<OrderEvent> events, BigDecimal codAmount) {}

    private final MerchantOrderRepository orders;
    private final ShopperEmailNotifications shopperEmails;

    public MerchantOrderController(MerchantOrderRepository orders) {
        this(orders, null);
    }

    @Autowired
    public MerchantOrderController(MerchantOrderRepository orders, ShopperEmailNotifications shopperEmails) {
        this.orders = orders;
        this.shopperEmails = shopperEmails;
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
        order.setRecipientEmail(blankToNull(request.recipientEmail()));
        order.setRecipientPhone(blankToNull(request.recipientPhone()));
        order.setCodAmount(request.codAmount());
        order.setTrackingNumber("SD-" + UUID.randomUUID().toString().replace("-", "")
                .substring(0, 10).toUpperCase());
        orders.save(order);
        if (shopperEmails != null) shopperEmails.orderReceived(order);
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

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    public static OrderView toView(MerchantOrder o) {
        return new OrderView(o.getId(), o.getExternalReference(), o.getTrackingNumber(),
                o.getRecipientName(), o.getDropoffAddress(), o.getWeightKg(),
                o.getStatus(), o.getParcelId(), o.getCreatedAt(), List.of(), o.getCodAmount());
    }
}

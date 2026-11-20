package swiftdrop.backend.merchant;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import swiftdrop.backend.merchant.registration.MerchantRepository;
import swiftdrop.backend.parcel.Parcel;
import swiftdrop.backend.parcel.ParcelRepository;
import swiftdrop.backend.parcel.ParcelStatus;
import swiftdrop.backend.tracking.StatusHistoryService;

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
    private final ParcelRepository parcels;
    private final MerchantRepository merchants;
    private final ObjectProvider<StatusHistoryService> history;

    /** Older call sites (Member 5's unit tests) that only store the order, without creating a parcel. */
    public MerchantOrderController(MerchantOrderRepository orders) {
        this(orders, null, null, null);
    }

    @Autowired
    public MerchantOrderController(MerchantOrderRepository orders, ParcelRepository parcels,
                                   MerchantRepository merchants, ObjectProvider<StatusHistoryService> history) {
        this.orders = orders;
        this.parcels = parcels;
        this.merchants = merchants;
        this.history = history;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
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
        // Member 10: every merchant order is also a parcel, so it reaches the dispatcher, the courier and tracking.
        if (parcels == null) {
            orders.save(order);
            return toView(order);
        }
        String sender = merchants == null ? "Merchant #" + merchantId : merchants.findById(merchantId).map(m -> m.getBusinessName()).orElse("Merchant #" + merchantId);
        Parcel parcel = new Parcel();
        parcel.setTrackingNumber(order.getTrackingNumber());
        parcel.setSenderName(sender);
        parcel.setReceiverName(request.recipientName().trim());
        parcel.setReceiverAddress(request.dropoffAddress().trim());
        parcel.setStatus(ParcelStatus.CREATED);
        parcel = parcels.save(parcel);
        order.setParcelId(parcel.getId());
        orders.save(order);
        StatusHistoryService statusHistory = history == null ? null : history.getIfAvailable();
        if (statusHistory != null) {
            statusHistory.record(parcel.getId(), parcel.getTrackingNumber(), null, ParcelStatus.CREATED.name(),
                    "merchant " + merchantId, "Created through the merchant API");
        }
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

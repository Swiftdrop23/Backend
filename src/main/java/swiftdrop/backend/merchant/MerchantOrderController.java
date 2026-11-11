package swiftdrop.backend.merchant;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;

@RestController
@RequestMapping("/api/v1/merchant/orders")
public class MerchantOrderController {

    public record CreateOrderRequest(
            @NotBlank @Size(max = 100) String externalReference,
            @NotBlank String receiverName,
            @NotBlank String receiverAddress) {}

    public record OrderView(Long id, String externalReference, String status,
                            Long parcelId, Instant createdAt) {}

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
        // TODO: Member 2 ge parcel service eka call karala parcelId set karanna
        // (receiverName, receiverAddress eka parcel eka hadaddi yawanna one)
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

    private static OrderView toView(MerchantOrder o) {
        return new OrderView(o.getId(), o.getExternalReference(), o.getStatus(),
                o.getParcelId(), o.getCreatedAt());
    }
}
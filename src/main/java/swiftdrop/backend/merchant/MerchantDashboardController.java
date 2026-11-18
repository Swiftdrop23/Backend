package swiftdrop.backend.merchant;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@RestController
@RequestMapping("/api/v1/merchant/dashboard/orders")
public class MerchantDashboardController {

    private final MerchantOrderRepository orders;

    public MerchantDashboardController(MerchantOrderRepository orders) {
        this.orders = orders;
    }

    // TODO: merchantId param eka ain karala login (JWT, Member 1) eken ganna
    @GetMapping
    public List<MerchantOrderController.OrderView> list(@RequestParam Long merchantId) {
        return orders.findByMerchantIdOrderByCreatedAtDesc(merchantId).stream()
                .map(MerchantOrderController::toView)
                .toList();
    }

    @GetMapping("/{id}")
    public MerchantOrderController.OrderView get(@PathVariable Long id, @RequestParam Long merchantId) {
        return orders.findByIdAndMerchantId(id, merchantId)
                .map(MerchantOrderController::toView)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found"));
    }
}
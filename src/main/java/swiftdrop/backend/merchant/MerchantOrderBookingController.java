package swiftdrop.backend.merchant;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import swiftdrop.backend.auth.AuthUser;
import swiftdrop.backend.auth.CurrentUser;
import swiftdrop.backend.auth.Role;
import swiftdrop.backend.merchant.registration.MerchantRepository;
import swiftdrop.backend.parcel.Parcel;
import swiftdrop.backend.parcel.ParcelRepository;
import swiftdrop.backend.parcel.ParcelStatus;
import swiftdrop.backend.tracking.StatusHistoryService;

/**
 * Member 10: the merchant books the delivery for an order that came in through the API. Only now is the parcel
 * created, so it appears for the dispatcher (sender = the shop's name) and tracking starts.
 */
@RestController
@RequestMapping("/api/v1/merchant/dashboard/orders")
public class MerchantOrderBookingController {

    private final MerchantOrderRepository orders;
    private final ParcelRepository parcels;
    private final MerchantRepository merchants;
    private final ObjectProvider<StatusHistoryService> history;

    public MerchantOrderBookingController(MerchantOrderRepository orders, ParcelRepository parcels,
                                          MerchantRepository merchants, ObjectProvider<StatusHistoryService> history) {
        this.orders = orders;
        this.parcels = parcels;
        this.merchants = merchants;
        this.history = history;
    }

    @PostMapping("/{id}/book")
    @Transactional
    public MerchantOrderController.OrderView book(@PathVariable Long id, HttpServletRequest request) {
        AuthUser user = CurrentUser.requireRole(request, Role.MERCHANT);
        if (user.merchantId() == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "This account is not linked to a merchant.");
        }
        MerchantOrder order = orders.findByIdAndMerchantId(id, user.merchantId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found"));
        if (order.getParcelId() != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The delivery for this order is already booked.");
        }
        if ("CANCELLED".equals(order.getStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This order was cancelled.");
        }

        String sender = merchants.findById(user.merchantId()).map(m -> m.getBusinessName())
                .orElse("Merchant #" + user.merchantId());
        Parcel parcel = new Parcel();
        parcel.setTrackingNumber(order.getTrackingNumber());
        parcel.setSenderName(sender);
        parcel.setReceiverName(order.getRecipientName() == null ? "Recipient" : order.getRecipientName().trim());
        parcel.setReceiverAddress(order.getDropoffAddress() == null ? "Address not provided" : order.getDropoffAddress().trim());
        parcel.setStatus(ParcelStatus.CREATED);
        parcel = parcels.save(parcel);

        order.setParcelId(parcel.getId());
        order.setStatus(ParcelStatus.CREATED.name());
        orders.save(order);

        StatusHistoryService statusHistory = history.getIfAvailable();
        if (statusHistory != null) {
            statusHistory.record(parcel.getId(), parcel.getTrackingNumber(), null, ParcelStatus.CREATED.name(),
                    "merchant " + user.merchantId(), "Delivery booked by " + sender);
        }
        return MerchantOrderController.toView(order);
    }
}

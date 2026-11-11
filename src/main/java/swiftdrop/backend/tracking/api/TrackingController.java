package swiftdrop.backend.tracking.api;

import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import swiftdrop.backend.tracking.ReceiptPdfRenderer;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import swiftdrop.backend.deliveryrequest.api.DeliveryAccess;
import swiftdrop.backend.tracking.TrackingQueryService;
import swiftdrop.backend.tracking.TrackingStore.HistoryFilter;

/**
 * Member 3: tracking, delivery history and parcel details.
 * Customer identity comes from {@link DeliveryAccess}, which Member 1's authentication adapter feeds.
 */
@RestController
@Profile("!worker")
@RequestMapping("/api/v1/tracking")
public class TrackingController {
    private final TrackingQueryService tracking;
    private final DeliveryAccess access;
    private final ReceiptPdfRenderer receipts;

    public TrackingController(TrackingQueryService tracking, DeliveryAccess access, ReceiptPdfRenderer receipts) {
        this.tracking = tracking;
        this.access = access;
        this.receipts = receipts;
    }

    /** Public mobile tracking page. No login; returns status and timeline only. */
    @GetMapping("/public/{trackingNumber}")
    public TrackingQueryService.PublicTracking trackPublic(@PathVariable String trackingNumber) {
        return tracking.trackPublic(trackingNumber).orElseThrow(TrackingApiException::parcelNotFound);
    }

    /** Delivery History list for the signed-in customer. filter = all | delivered | in_progress | failed. */
    @GetMapping("/history")
    public TrackingQueryService.HistoryPage history(@RequestParam(required = false) String filter,
                                                    @RequestParam(defaultValue = "0") int page,
                                                    @RequestParam(defaultValue = "20") int size) {
        var customer = access.customer();
        access.requirePersistence();
        return tracking.history(customer.customerId(), HistoryFilter.parse(filter), page, size);
    }

    /** Delivery details and Live Tracking pages. Another customer's parcel looks the same as a missing one. */
    @GetMapping("/parcels/{trackingNumber}")
    public TrackingQueryService.ParcelDetails details(@PathVariable String trackingNumber) {
        var customer = access.customer();
        access.requirePersistence();
        return tracking.details(customer.customerId(), trackingNumber).orElseThrow(TrackingApiException::parcelNotFound);
    }

    /** Receipt PDF download. Owner only, same check as the details page. */
    @GetMapping("/parcels/{trackingNumber}/receipt.pdf")
    public ResponseEntity<byte[]> receipt(@PathVariable String trackingNumber) {
        var customer = access.customer();
        access.requirePersistence();
        var parcel = tracking.details(customer.customerId(), trackingNumber).orElseThrow(TrackingApiException::parcelNotFound);
        byte[] pdf = receipts.render(parcel);
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("SwiftDrop-receipt-" + parcel.trackingNumber() + ".pdf").build().toString())
                .body(pdf);
    }
}

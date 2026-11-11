package swiftdrop.backend.parcel;

import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.http.HttpStatus;

import java.util.List;
import swiftdrop.backend.deliveryrequest.api.DeliveryAccess;
import swiftdrop.backend.deliveryrequest.api.DeliveryApiException;

@RestController
@Profile("!worker")
@RequestMapping("/api/parcels")
@RequiredArgsConstructor
public class ParcelController {

    private final ParcelService parcelService;
    private final DeliveryAccess access;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Parcel create(@RequestBody(required = false) LegacyParcelRequest request) {
        if (access.persistenceEnabled()) {
            throw new DeliveryApiException(410, "LEGACY_CREATION_DISABLED", "Use authenticated delivery quote confirmation.");
        }
        if (request == null || blank(request.senderName()) || blank(request.receiverName()) || blank(request.receiverAddress())) {
            throw new DeliveryApiException(422, "VALIDATION_FAILED", "Sender, recipient and recipient address are required.");
        }
        return parcelService.createLegacy(request.senderName(), request.receiverName(), request.receiverAddress());
    }

    public record LegacyParcelRequest(String senderName, String receiverName, String receiverAddress) {}
    private boolean blank(String value) { return value == null || value.isBlank(); }

    @GetMapping
    public List<Parcel> getAll() {
        if (!access.persistenceEnabled()) return parcelService.getAllLegacy();
        var customer = access.customer();
        access.requirePersistence();
        return parcelService.getAllForCustomer(customer.customerId());
    }

    @GetMapping("/track/{trackingNumber}")
    public Parcel track(@PathVariable String trackingNumber) {
        if (!access.persistenceEnabled()) return parcelService.trackLegacy(trackingNumber)
                .orElseThrow(() -> new DeliveryApiException(404, "PARCEL_NOT_FOUND", "Parcel not found."));
        var customer = access.customer();
        access.requirePersistence();
        return parcelService.trackForCustomer(customer.customerId(), trackingNumber)
                .orElseThrow(() -> new DeliveryApiException(404, "PARCEL_NOT_FOUND", "Parcel not found."));
    }
}

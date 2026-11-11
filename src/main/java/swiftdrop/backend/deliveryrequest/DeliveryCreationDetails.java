package swiftdrop.backend.deliveryrequest;

/** Provisional frontend creation fields, separate from immutable quoted addresses/measurements. */
public record DeliveryCreationDetails(String recipientName, String recipientPhone) {

    /** Called only after domain validation; no country-specific phone normalization is assumed. */
    DeliveryCreationDetails canonical() {
        return new DeliveryCreationDetails(recipientName.strip(), recipientPhone.strip());
    }
}

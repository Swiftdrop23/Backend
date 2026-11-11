package swiftdrop.backend.deliveryrequest;

@FunctionalInterface
public interface DeliveryQuoteCalculator {
    DeliveryQuoteResult quote(DeliveryQuoteRequest request);
}

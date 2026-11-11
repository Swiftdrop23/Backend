package swiftdrop.backend.deliveryrequest;

import swiftdrop.backend.pricing.QuoteRequest;
import swiftdrop.backend.pricing.QuoteResult;
import swiftdrop.backend.pricing.ZoneQuoteRequest;
import swiftdrop.backend.pricing.ZoneWeightPricingStrategy;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

/** Each calculation uses one configuration snapshot; no mappings or rates are supplied here. */
public final class ConfiguredDeliveryPricing implements DeliveryQuoteCalculator {
    private final DeliveryPricingConfigurationProvider provider;

    public ConfiguredDeliveryPricing(DeliveryPricingConfigurationProvider provider) {
        this.provider = provider;
    }

    public record Calculation(DeliveryQuoteResult result, String revision, ZoneResolution.Resolved zones) {}

    public Calculation calculate(DeliveryQuoteRequest request) {
        var available = Objects.requireNonNull(provider.current());
        if (available.isEmpty()) {
            // Still validate before reporting configuration unavailable.
            return new Calculation(new DeliveryQuoteService().quote(request), null, null);
        }
        var snapshot = available.get();
        AtomicReference<ZoneResolution> resolved = new AtomicReference<>();
        var service = new DeliveryQuoteService((pickup, dropoff) -> {
            ZoneResolution value = snapshot.resolver().resolve(pickup, dropoff);
            resolved.set(value);
            return value;
        }, new ZoneWeightPricingStrategy(() -> java.util.Optional.of(snapshot.rules())));
        DeliveryQuoteResult result = service.quote(request);
        return new Calculation(result, snapshot.revision(),
                resolved.get() instanceof ZoneResolution.Resolved zones ? zones : null);
    }

    @Override
    public DeliveryQuoteResult quote(DeliveryQuoteRequest request) {
        return calculate(request).result();
    }

    /** Indicative estimate only; it does not invent dimensions or issue a confirmable quote. */
    public QuoteResult estimate(QuoteRequest request) {
        var available = Objects.requireNonNull(provider.current());
        if (available.isEmpty()) return new QuoteResult.PricingUnavailable();
        var snapshot = available.get();
        ZoneResolution resolution = snapshot.resolver().resolve(request.pickupLocation(), request.dropOffLocation());
        return switch (resolution) {
            case ZoneResolution.Unavailable ignored -> new QuoteResult.PricingUnavailable();
            case ZoneResolution.Unsupported ignored -> new QuoteResult.Unsupported(QuoteResult.UnsupportedReason.ZONE_PAIR);
            case ZoneResolution.Resolved zones -> new ZoneWeightPricingStrategy(() -> java.util.Optional.of(snapshot.rules()))
                    .quote(new ZoneQuoteRequest(zones.pickupZone(), zones.dropOffZone(), request.parcelWeight()));
        };
    }
}

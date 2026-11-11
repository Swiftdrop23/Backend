package swiftdrop.backend.deliveryrequest;

import swiftdrop.backend.pricing.PricingStrategy;
import swiftdrop.backend.pricing.QuoteResult;
import swiftdrop.backend.pricing.ZoneQuoteRequest;
import swiftdrop.backend.pricing.ZoneWeightPricingStrategy;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Plain application service. Future authenticated callers must enforce access and ownership. */
public final class DeliveryQuoteService implements DeliveryQuoteCalculator {

    private final LocationZoneResolver zoneResolver;
    private final PricingStrategy pricingStrategy;

    /** No configuration is installed by default, so estimates remain explicitly unavailable. */
    public DeliveryQuoteService() {
        this((pickup, dropOff) -> new ZoneResolution.Unavailable(), new ZoneWeightPricingStrategy());
    }

    public DeliveryQuoteService(LocationZoneResolver zoneResolver, PricingStrategy pricingStrategy) {
        this.zoneResolver = Objects.requireNonNull(zoneResolver, "Location zone resolver is required");
        this.pricingStrategy = Objects.requireNonNull(pricingStrategy, "Pricing strategy is required");
    }

    public DeliveryQuoteResult quote(DeliveryQuoteRequest request) {
        List<DeliveryValidationError> errors = validate(request);
        if (!errors.isEmpty()) {
            return new DeliveryQuoteResult.Invalid(errors);
        }

        ZoneResolution resolution = Objects.requireNonNull(
                zoneResolver.resolve(request.pickupAddress(), request.dropoffAddress()),
                "Resolver must return a zone resolution outcome");
        return switch (resolution) {
            case ZoneResolution.Unavailable ignored -> new DeliveryQuoteResult.Unavailable(
                    DeliveryQuoteResult.UnavailableReason.ZONE_CONFIGURATION);
            case ZoneResolution.Unsupported unsupported -> new DeliveryQuoteResult.Unsupported(
                    unsupported.location() == ZoneResolution.Location.PICKUP
                            ? DeliveryQuoteResult.UnsupportedReason.PICKUP_LOCATION
                            : DeliveryQuoteResult.UnsupportedReason.DROP_OFF_LOCATION);
            case ZoneResolution.Resolved resolved -> calculate(request, resolved);
        };
    }

    private DeliveryQuoteResult calculate(DeliveryQuoteRequest request, ZoneResolution.Resolved zones) {
        QuoteResult result = Objects.requireNonNull(pricingStrategy.quote(new ZoneQuoteRequest(
                zones.pickupZone(), zones.dropOffZone(), request.parcel().weightKg())),
                "Pricing strategy must return a quote outcome");
        return switch (result) {
            case QuoteResult.Priced priced -> new DeliveryQuoteResult.Quoted(priced);
            case QuoteResult.PricingUnavailable ignored -> new DeliveryQuoteResult.Unavailable(
                    DeliveryQuoteResult.UnavailableReason.PRICING_CONFIGURATION);
            case QuoteResult.Unsupported unsupported -> new DeliveryQuoteResult.Unsupported(
                    switch (unsupported.reason()) {
                        case ZONE_PAIR -> DeliveryQuoteResult.UnsupportedReason.ZONE_PAIR;
                        case WEIGHT -> DeliveryQuoteResult.UnsupportedReason.WEIGHT;
                    });
        };
    }

    private List<DeliveryValidationError> validate(DeliveryQuoteRequest request) {
        List<DeliveryValidationError> errors = new ArrayList<>();
        if (request == null) {
            errors.add(required("request", "Delivery quote request is required"));
            return errors;
        }
        if (request.pickupAddress() == null || request.pickupAddress().isBlank()) {
            errors.add(required("pickupAddress", "Pickup address is required"));
        }
        if (request.dropoffAddress() == null || request.dropoffAddress().isBlank()) {
            errors.add(required("dropoffAddress", "Drop-off address is required"));
        }
        if (request.parcel() == null) {
            errors.add(required("parcel", "Parcel details are required"));
        } else {
            validatePositive(request.parcel().weightKg(), "parcel.weightKg", "Weight in kg", errors);
            DeliveryQuoteRequest.DimensionsCm dimensions = request.parcel().dimensionsCm();
            if (dimensions == null) {
                errors.add(required("parcel.dimensionsCm", "Parcel dimensions in cm are required"));
            } else {
                validatePositive(dimensions.length(), "parcel.dimensionsCm.length", "Length in cm", errors);
                validatePositive(dimensions.width(), "parcel.dimensionsCm.width", "Width in cm", errors);
                validatePositive(dimensions.height(), "parcel.dimensionsCm.height", "Height in cm", errors);
            }
        }
        return errors;
    }

    private void validatePositive(BigDecimal value, String field, String label,
                                  List<DeliveryValidationError> errors) {
        if (value == null) {
            errors.add(required(field, label + " is required"));
        } else if (value.signum() <= 0) {
            errors.add(new DeliveryValidationError(field,
                    DeliveryValidationError.Code.MUST_BE_POSITIVE, label + " must be positive"));
        }
    }

    private DeliveryValidationError required(String field, String message) {
        return new DeliveryValidationError(field, DeliveryValidationError.Code.REQUIRED, message);
    }
}

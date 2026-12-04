package swiftdrop.backend.deliveryrequest.api;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import swiftdrop.backend.deliveryrequest.*;
import swiftdrop.backend.deliveryrequest.persistence.JdbcDeliveryRepository;
import swiftdrop.backend.payment.PaymentService;
import swiftdrop.backend.pricing.QuoteRequest;
import swiftdrop.backend.pricing.QuoteResult;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

@RestController
@Profile("!worker")
@RequestMapping("/api/v1")
public class DeliveryController {
    private final DeliveryAccess access;
    private final ConfiguredDeliveryPricing pricing;
    private final JdbcDeliveryRepository repository;
    private final ConfirmedDeliveryService creation;
    private final Clock clock;
    private final Duration validity;
    private final PaymentService payments;

    public DeliveryController(DeliveryAccess access, ConfiguredDeliveryPricing pricing, JdbcDeliveryRepository repository,
                              ConfirmedDeliveryService creation, Clock clock,
                              @Value("${swiftdrop.delivery.quote-validity:}") String validity, PaymentService payments) {
        this.access = access; this.pricing = pricing; this.repository = repository; this.creation = creation; this.clock = clock;
        this.payments = payments;
        this.validity = validity.isBlank() ? null : Duration.parse(validity);
        if (this.validity != null && (this.validity.isZero() || this.validity.isNegative())) {
            throw new IllegalArgumentException("Quote validity must be positive when configured");
        }
    }

    public record Fee(String amount, String currency) {}
    public record QuoteResponse(String quoteId, Fee fee, String expiresAt, String pricingVersion) {}
    public record Recipient(String name, String phone) {}
    /** paymentMethod: CASH (default, paid to the courier at pickup) or ONLINE. */
    public record ConfirmationRequest(String quoteId, Recipient recipient, String paymentMethod) {}
    public record CreationResponse(String deliveryId, String quoteId, String trackingNumber, String status, Fee fee, String createdAt) {}
    public record EstimateRequest(String pickupCity, String dropoffCity, BigDecimal weightKg) {}
    public record EstimateResponse(Fee fee, boolean indicative) {}

    @PostMapping("/delivery-estimates")
    public EstimateResponse estimate(@RequestBody EstimateRequest request) {
        QuoteRequest input;
        try { input = new QuoteRequest(request.pickupCity(), request.dropoffCity(), request.weightKg()); }
        catch (IllegalArgumentException ex) { throw new DeliveryApiException(422, "VALIDATION_FAILED", ex.getMessage()); }
        return switch (pricing.estimate(input)) {
            case QuoteResult.Priced value -> new EstimateResponse(fee(value), true);
            case QuoteResult.PricingUnavailable ignored -> throw unavailablePricing();
            case QuoteResult.Unsupported ignored -> throw new DeliveryApiException(422,
                    "UNSUPPORTED_ROUTE_OR_WEIGHT", "This route or weight is not supported by the configured service.");
        };
    }

    @PostMapping("/customer/delivery-quotes")
    public ResponseEntity<QuoteResponse> quote(@RequestBody DeliveryQuoteRequest request) {
        var customer = access.customer();
        access.requirePersistence();
        return ResponseEntity.status(201).body(issue(customer, request));
    }

    private QuoteResponse issue(CustomerIdentityProvider.Authenticated customer, DeliveryQuoteRequest request) {
        var calculation = pricing.calculate(request);
        switch (calculation.result()) {
            case DeliveryQuoteResult.Invalid invalid -> throw new DeliveryApiException(422, "VALIDATION_FAILED",
                    "Check the highlighted fields.", invalid.errors(), null);
            case DeliveryQuoteResult.Unavailable ignored -> throw unavailablePricing();
            case DeliveryQuoteResult.Unsupported unsupported -> throw new DeliveryApiException(422,
                    "UNSUPPORTED_" + unsupported.reason().name(), switch (unsupported.reason().name()) {
                case "PICKUP_LOCATION" -> "We could not match the pickup address to a town we serve. Write the town as its own part after a comma, for example: 12 Main Street, Kandy. Ask SwiftDrop AI if you are not sure a town is covered.";
                case "DROP_OFF_LOCATION" -> "We could not match the drop-off address to a town we serve. Write the town as its own part after a comma, for example: 45 Lake Road, Galle. Ask SwiftDrop AI if you are not sure a town is covered.";
                case "ZONE_PAIR" -> "We do not deliver between these two areas yet. Try a different pickup or drop-off town.";
                case "WEIGHT" -> "This parcel is heavier than our current rates allow. Try a lighter parcel or split it into two.";
                default -> "This location, route, or weight is not supported.";
            });
            case DeliveryQuoteResult.Quoted ignored -> { }
        }
        if (validity == null) throw new DeliveryApiException(503, "QUOTE_CONFIGURATION_UNAVAILABLE",
                "Quote validity has not been configured.");
        Instant issued = clock.instant();
        var stored = repository.insert(customer, request, calculation, issued, issued.plus(validity));
        return response(stored);
    }

    @PostMapping("/customer/deliveries")
    public ResponseEntity<CreationResponse> confirm(@RequestBody ConfirmationRequest request) {
        var customer = access.customer();
        access.requirePersistence();
        PaymentService.Method method = PaymentService.parseMethod(request.paymentMethod());
        if (method == null) {
            throw new DeliveryApiException(422, "VALIDATION_FAILED", "Choose cash on pickup or online payment.");
        }
        if (method == PaymentService.Method.ONLINE) {
            throw new DeliveryApiException(422, "VALIDATION_FAILED", "Online payment is coming soon. Choose cash on pickup.");
        }
        var recipient = request.recipient();
        var result = creation.create(request.quoteId(), recipient == null ? null
                : new DeliveryCreationDetails(recipient.name(), recipient.phone()));
        return switch (result) {
            case DeliveryCreationResult.Created created -> {
                payments.recordDeliveryFee(created.parcel().parcelId(), method);
                yield ResponseEntity.status(201).body(response(created));
            }
            case DeliveryCreationResult.Conflict ignored -> throw new DeliveryApiException(409, "CONFIRMATION_CONFLICT",
                    "This quote was already confirmed with different recipient details.");
            case DeliveryCreationResult.Unauthenticated ignored -> throw new DeliveryApiException(401, "UNAUTHENTICATED", "Sign in again.");
            case DeliveryCreationResult.Unavailable ignored -> throw new DeliveryApiException(503, "DELIVERY_UNAVAILABLE",
                    "Delivery creation is unavailable. Retry the same quote and recipient details.");
            case DeliveryCreationResult.ModelUnsupported ignored -> throw new DeliveryApiException(503, "DELIVERY_UNAVAILABLE",
                    "Delivery persistence is not ready.");
            case DeliveryCreationResult.Rejected rejected -> throw rejection(customer, request.quoteId(), rejected.decision());
        };
    }

    @GetMapping("/customer/deliveries/by-quote/{quoteId}")
    public CreationResponse receipt(@PathVariable String quoteId) {
        var customer = access.customer();
        access.requirePersistence();
        return repository.find(customer, quoteId, false).flatMap(repository::completed).map(this::response)
                .orElseThrow(() -> new DeliveryApiException(404, "DELIVERY_NOT_FOUND", "Delivery not found."));
    }

    private DeliveryApiException rejection(CustomerIdentityProvider.Authenticated customer, String reference,
                                           QuoteConfirmationResult decision) {
        return switch (decision) {
            case QuoteConfirmationResult.Invalid invalid -> new DeliveryApiException(422, "VALIDATION_FAILED",
                    "Check the highlighted fields.", invalid.validation().errors(), null);
            case QuoteConfirmationResult.QuoteNotFound ignored -> new DeliveryApiException(404, "QUOTE_NOT_FOUND", "Quote not found.");
            case QuoteConfirmationResult.Expired ignored -> new DeliveryApiException(409, "QUOTE_EXPIRED", "Request and review a new quote.");
            case QuoteConfirmationResult.Unavailable ignored -> unavailablePricing();
            case QuoteConfirmationResult.Unsupported ignored -> new DeliveryApiException(422, "UNSUPPORTED_ROUTE_OR_WEIGHT",
                    "This delivery is no longer supported.");
            case QuoteConfirmationResult.PriceChanged ignored -> {
                var previous = repository.find(customer, reference, false)
                        .orElseThrow(() -> new DeliveryApiException(404, "QUOTE_NOT_FOUND", "Quote not found."));
                QuoteResponse replacement = issue(customer, previous.snapshot().details());
                yield new DeliveryApiException(409, "QUOTE_PRICE_CHANGED", "The fee changed. Review and confirm the new quote.",
                        List.of(), replacement);
            }
            case QuoteConfirmationResult.MayProceed ignored -> throw new IllegalStateException("MayProceed cannot be a rejection");
        };
    }

    private QuoteResponse response(JdbcDeliveryRepository.StoredQuote stored) {
        return new QuoteResponse(stored.snapshot().quoteId(), fee(stored.snapshot().presentedPrice()),
                stored.expiresAt().toString(), stored.revision());
    }

    private CreationResponse response(DeliveryCreationResult.Created created) {
        return new CreationResponse(created.parcel().parcelId().toString(), created.accepted().quoteId(), created.parcel().trackingNumber(),
                "CREATED", fee(created.accepted().acceptedFee()), created.parcel().createdAt().toString());
    }

    private Fee fee(QuoteResult.Priced price) { return new Fee(price.quotedAmount().toPlainString(), price.currency().getCurrencyCode()); }
    private DeliveryApiException unavailablePricing() {
        return new DeliveryApiException(503, "PRICING_UNAVAILABLE", "Delivery pricing or zone configuration is not available.");
    }
}
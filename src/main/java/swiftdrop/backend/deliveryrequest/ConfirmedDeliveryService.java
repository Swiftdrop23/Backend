package swiftdrop.backend.deliveryrequest;

import swiftdrop.backend.parcel.ConfirmedParcelCreation;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Internal orchestration; no permissive identity/store defaults and no public endpoint. */
public final class ConfirmedDeliveryService {

    private final CustomerIdentityProvider identityProvider;
    private final QuoteConfirmationService confirmationService;
    private final ConfirmedDeliveryStore store;
    private final ConfirmedParcelCreation parcelCreation;

    public ConfirmedDeliveryService(CustomerIdentityProvider identityProvider,
                                    QuoteConfirmationService confirmationService, ConfirmedDeliveryStore store,
                                    ConfirmedParcelCreation parcelCreation) {
        this.identityProvider = Objects.requireNonNull(identityProvider, "Customer identity provider is required");
        this.confirmationService = Objects.requireNonNull(confirmationService, "Confirmation service is required");
        this.store = Objects.requireNonNull(store, "Confirmation persistence boundary is required");
        this.parcelCreation = Objects.requireNonNull(parcelCreation, "Existing parcel creation boundary is required");
    }

    /** Caller supplies reference/recipient details, never customer identity, price, or quote inputs. */
    public DeliveryCreationResult create(String quoteId, DeliveryCreationDetails creationDetails) {
        CustomerIdentityProvider.Identity identity = Objects.requireNonNull(identityProvider.currentCustomer(),
                "Identity provider must return an explicit outcome");
        return switch (identity) {
            case CustomerIdentityProvider.Unauthenticated ignored -> new DeliveryCreationResult.Unauthenticated();
            case CustomerIdentityProvider.Unavailable ignored -> new DeliveryCreationResult.Unavailable(
                    DeliveryCreationResult.UnavailableReason.IDENTITY);
            case CustomerIdentityProvider.Authenticated customer -> createForCustomer(customer, quoteId, creationDetails);
        };
    }

    private DeliveryCreationResult createForCustomer(CustomerIdentityProvider.Authenticated customer, String quoteId,
                                                     DeliveryCreationDetails creationDetails) {
        List<DeliveryValidationError> errors = new ArrayList<>();
        if (quoteId == null || quoteId.isBlank()) {
            errors.add(required("quoteId", "Issued quote reference is required"));
        }
        if (creationDetails == null) {
            errors.add(required("recipient", "Recipient details are required"));
        } else {
            if (creationDetails.recipientName() == null || creationDetails.recipientName().isBlank()) {
                errors.add(required("recipient.name", "Recipient name is required"));
            }
            if (creationDetails.recipientPhone() == null || creationDetails.recipientPhone().isBlank()) {
                errors.add(required("recipient.phone", "Recipient phone is required"));
            }
        }
        if (!errors.isEmpty()) {
            return new DeliveryCreationResult.Rejected(new QuoteConfirmationResult.Invalid(new DeliveryQuoteResult.Invalid(errors)));
        }
        DeliveryCreationDetails canonical = creationDetails.canonical();
        return Objects.requireNonNull(store.confirmAtomically(customer, quoteId,
                state -> decide(customer, quoteId, canonical, state)), "Store must return an explicit outcome");
    }

    private DeliveryCreationResult decide(CustomerIdentityProvider.Authenticated customer, String quoteId,
                                          DeliveryCreationDetails creationDetails, ConfirmedDeliveryStore.State state) {
        return switch (state.issuedQuote()) {
            case IssuedQuoteLookupResult.NotFound ignored -> notFound();
            case IssuedQuoteLookupResult.Unavailable ignored -> new DeliveryCreationResult.Rejected(
                    new QuoteConfirmationResult.Unavailable(QuoteConfirmationResult.UnavailableReason.ISSUED_QUOTE_LOOKUP));
            case IssuedQuoteLookupResult.Found found -> decideOwned(customer, quoteId, creationDetails, found.quote(), state);
        };
    }

    private DeliveryCreationResult decideOwned(CustomerIdentityProvider.Authenticated customer, String quoteId,
                                               DeliveryCreationDetails creationDetails, IssuedQuoteSnapshot issued,
                                               ConfirmedDeliveryStore.State state) {
        if (!issued.belongsTo(customer, quoteId)) {
            return notFound();
        }
        if (state.completed().isPresent()) {
            DeliveryCreationResult.Created existing = state.completed().get();
            if (!existing.accepted().customerId().equals(customer.customerId())
                    || !existing.accepted().quoteId().equals(quoteId)) {
                return notFound();
            }
            return existing.accepted().creationDetails().equals(creationDetails)
                    ? existing : new DeliveryCreationResult.Conflict();
        }
        QuoteConfirmationResult decision = confirmationService.evaluateSnapshot(customer, quoteId, issued);
        if (!(decision instanceof QuoteConfirmationResult.MayProceed accepted)) {
            return new DeliveryCreationResult.Rejected(decision);
        }
        ConfirmedParcelCreation.Command command = new ConfirmedParcelCreation.Command(
                quoteId, customer.customerId(), accepted.details(), accepted.currentQuote().price(), creationDetails);
        ConfirmedParcelCreation.Result result = Objects.requireNonNull(parcelCreation.createConfirmed(command),
                "Parcel creation must return an explicit outcome");
        return switch (result) {
            case ConfirmedParcelCreation.Created created -> new DeliveryCreationResult.Created(command, created.receipt());
            case ConfirmedParcelCreation.UnsupportedModel model -> new DeliveryCreationResult.ModelUnsupported(model);
            case ConfirmedParcelCreation.Unavailable ignored -> new DeliveryCreationResult.Unavailable(
                    DeliveryCreationResult.UnavailableReason.PARCEL_CREATION);
        };
    }

    private DeliveryCreationResult notFound() {
        return new DeliveryCreationResult.Rejected(new QuoteConfirmationResult.QuoteNotFound());
    }

    private DeliveryValidationError required(String field, String message) {
        return new DeliveryValidationError(field, DeliveryValidationError.Code.REQUIRED, message);
    }
}

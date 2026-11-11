package swiftdrop.backend.deliveryrequest;

import swiftdrop.backend.parcel.ConfirmedParcelCreation;

import java.util.Objects;

public sealed interface DeliveryCreationResult permits DeliveryCreationResult.Created,
        DeliveryCreationResult.Rejected, DeliveryCreationResult.Unauthenticated,
        DeliveryCreationResult.Unavailable, DeliveryCreationResult.ModelUnsupported, DeliveryCreationResult.Conflict {

    /** Same quote reference with different canonical creation details requires a new decision/review. */
    record Conflict() implements DeliveryCreationResult {}

    /** Store this complete outcome, not just a tracking number, for replay of accepted details. */
    record Created(ConfirmedParcelCreation.Command accepted, ConfirmedParcelCreation.Receipt parcel)
            implements DeliveryCreationResult {
        public Created {
            Objects.requireNonNull(accepted, "Accepted delivery data is required");
            Objects.requireNonNull(parcel, "Created parcel receipt is required");
        }
    }

    record Rejected(QuoteConfirmationResult decision) implements DeliveryCreationResult {
        public Rejected {
            Objects.requireNonNull(decision, "Rejection decision is required");
            if (decision instanceof QuoteConfirmationResult.MayProceed) {
                throw new IllegalArgumentException("MayProceed is not a rejection");
            }
        }
    }

    record Unauthenticated() implements DeliveryCreationResult {}

    enum UnavailableReason { IDENTITY, OWNERSHIP, CONFIRMATION_PERSISTENCE, PARCEL_CREATION }

    record Unavailable(UnavailableReason reason) implements DeliveryCreationResult {
        public Unavailable {
            Objects.requireNonNull(reason, "Unavailable reason is required");
        }
    }

    record ModelUnsupported(ConfirmedParcelCreation.UnsupportedModel model) implements DeliveryCreationResult {
        public ModelUnsupported {
            Objects.requireNonNull(model, "Model gaps are required");
        }
    }
}

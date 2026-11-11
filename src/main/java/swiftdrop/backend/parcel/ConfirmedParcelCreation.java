package swiftdrop.backend.parcel;

import swiftdrop.backend.deliveryrequest.DeliveryQuoteRequest;
import swiftdrop.backend.deliveryrequest.DeliveryCreationDetails;
import swiftdrop.backend.pricing.QuoteResult;

import java.util.Objects;
import java.util.Set;
import java.time.Instant;

/**
 * Internal confirmed-creation extension of the existing parcel boundary.
 * Implementations must preserve every command field and use the existing tracking generator.
 * No implementation may silently translate CREATED to PENDING or discard accepted fee/ownership.
 */
@FunctionalInterface
public interface ConfirmedParcelCreation {

    Result createConfirmed(Command command);

    enum InitialState { CREATED }

    record Command(String quoteId, String customerId, DeliveryQuoteRequest details, QuoteResult.Priced acceptedFee,
                   DeliveryCreationDetails creationDetails) {
        public Command {
            if (quoteId == null || quoteId.isBlank() || customerId == null || customerId.isBlank()) {
                throw new IllegalArgumentException("Quote and authenticated customer identifiers are required");
            }
            Objects.requireNonNull(details, "Confirmed delivery details are required");
            Objects.requireNonNull(acceptedFee, "Accepted server-calculated fee is required");
            Objects.requireNonNull(creationDetails, "Creation details are required");
        }

        public InitialState initialState() {
            return InitialState.CREATED;
        }
    }

    record Receipt(Long parcelId, String trackingNumber, Instant createdAt) {
        public Receipt(Long parcelId, String trackingNumber) {
            this(parcelId, trackingNumber, null);
        }
        public Receipt {
            if (parcelId == null || parcelId <= 0 || trackingNumber == null || trackingNumber.isBlank()) {
                throw new IllegalArgumentException("Created parcel identifier and tracking number are required");
            }
        }
    }

    sealed interface Result permits Created, UnsupportedModel, Unavailable {}

    /** Returned only after all command data, including CREATED and accepted fee, is preserved. */
    record Created(Receipt receipt) implements Result {
        public Created {
            Objects.requireNonNull(receipt, "Created parcel receipt is required");
        }
    }

    enum ModelGap {
        CREATED_STATE,
        CUSTOMER_AND_QUOTE_LINK,
        ACCEPTED_FEE_AND_CURRENCY,
        PICKUP_AND_PARCEL_MEASUREMENTS,
        SENDER_AND_RECIPIENT_DETAILS
    }

    record UnsupportedModel(Set<ModelGap> gaps) implements Result {
        public UnsupportedModel {
            gaps = Set.copyOf(gaps);
            if (gaps.isEmpty()) {
                throw new IllegalArgumentException("Unsupported model must identify missing capabilities");
            }
        }
    }

    record Unavailable() implements Result {}
}

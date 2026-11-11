package swiftdrop.backend.deliveryrequest;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * Persistence/serialization boundary, with no production implementation in this milestone.
 * Query/lock by the authenticated owner and quote reference, serialize globally by quote across
 * processes, and load its immutable snapshot and completed result consistently.
 * Invoke the decision once while holding that transaction boundary.
 * The decision checks owner/reference and chooses replay, conflict, rejection, or new creation.
 * Persist a new Created result together with parcel creation/quote consumption in that SAME
 * transaction; do not overwrite an existing result. Other outcomes must not consume the quote.
 * Return only after commit. On unavailable storage return Unavailable(CONFIRMATION_PERSISTENCE).
 * A real database transaction and global UNIQUE quote linkage are required for durable safety.
 * A Java callback or serialized test double cannot roll back an independent parcel write.
 */
@FunctionalInterface
public interface ConfirmedDeliveryStore {

    DeliveryCreationResult confirmAtomically(CustomerIdentityProvider.Authenticated customer, String quoteId,
                                             Function<State, DeliveryCreationResult> decision);

    /** Retrieved by the persistence adapter, never supplied by the public caller. */
    record State(IssuedQuoteLookupResult issuedQuote, Optional<DeliveryCreationResult.Created> completed) {
        public State {
            Objects.requireNonNull(issuedQuote, "Issued quote lookup outcome is required");
            Objects.requireNonNull(completed, "Completed confirmation Optional is required");
        }
    }
}

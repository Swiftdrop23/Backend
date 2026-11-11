package swiftdrop.backend.deliveryrequest;

import java.util.Objects;

public sealed interface IssuedQuoteLookupResult permits IssuedQuoteLookupResult.Found,
        IssuedQuoteLookupResult.NotFound, IssuedQuoteLookupResult.Unavailable {

    /** Server snapshot; details are revalidated rather than assumed valid merely because stored. */
    record Found(IssuedQuoteSnapshot quote) implements IssuedQuoteLookupResult {

        public Found {
            Objects.requireNonNull(quote, "Server-issued quote snapshot is required");
        }
    }

    /** Also used for inaccessible quotes to avoid disclosing another customer's quote. */
    record NotFound() implements IssuedQuoteLookupResult {}

    /** Retrieval/configuration is unavailable; this does not mean the quote does not exist. */
    record Unavailable() implements IssuedQuoteLookupResult {}
}

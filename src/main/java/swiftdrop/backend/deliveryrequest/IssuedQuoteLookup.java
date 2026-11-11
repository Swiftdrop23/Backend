package swiftdrop.backend.deliveryrequest;

/**
 * Trusted server-issued quote retrieval boundary; never implement this from client price data.
 * A future adapter must query by authenticated owner and reference, returning NotFound for a
 * missing or inaccessible quote. Domain logic additionally verifies the snapshot owner/reference.
 * There is deliberately no permissive default implementation.
 */
@FunctionalInterface
public interface IssuedQuoteLookup {

    IssuedQuoteLookupResult findForConfirmation(CustomerIdentityProvider.Authenticated customer, String quoteId);
}

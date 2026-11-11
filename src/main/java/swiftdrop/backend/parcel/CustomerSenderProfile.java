package swiftdrop.backend.parcel;

import java.util.Optional;

/** Member 1 profile lookup. Missing integration must not invent a sender name. */
@FunctionalInterface
public interface CustomerSenderProfile {
    Optional<String> senderName(String authenticatedCustomerId);
}

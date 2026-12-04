package swiftdrop.backend.auth;

import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;
import swiftdrop.backend.deliveryrequest.CustomerIdentityProvider;

import java.util.Optional;

/**
 * Connects Member 1's sign-in to the delivery, tracking and notification modules.
 * Replaces the "Unavailable" placeholder in DeliveryConfiguration: the customer id comes only
 * from a verified access token with the CUSTOMER role, never from the request body.
 */
@Component
@Primary
public class JwtCustomerIdentityProvider implements CustomerIdentityProvider {

    @Override
    public Identity currentCustomer() {
        Optional<AuthUser> user = CurrentUser.fromCurrentRequest();
        if (user.isPresent() && user.get().role() == Role.CUSTOMER) {
            return new Authenticated(user.get().id());
        }
        return new Unauthenticated();
    }
}

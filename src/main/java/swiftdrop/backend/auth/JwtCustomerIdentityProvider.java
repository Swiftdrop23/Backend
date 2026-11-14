package swiftdrop.backend.auth;

import org.springframework.context.annotation.Profile;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import swiftdrop.backend.deliveryrequest.CustomerIdentityProvider;

/**
 * The real implementation of the delivery module's identity boundary: only a valid JWT whose role is CUSTOMER
 * is accepted, and the customer id is the JWT subject (users.id). Nothing is read from the request body.
 */
@Component
@Profile("!worker")
public class JwtCustomerIdentityProvider implements CustomerIdentityProvider {

    @Override
    public Identity currentCustomer() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken token) || !authentication.isAuthenticated()) {
            return new Unauthenticated();
        }
        if (!Role.CUSTOMER.name().equals(token.getToken().getClaimAsString("role"))) {
            return new Unauthenticated();
        }
        String subject = token.getToken().getSubject();
        if (subject == null || subject.isBlank()) return new Unauthenticated();
        return new Authenticated(subject);
    }
}

package swiftdrop.backend.auth;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.server.ResponseStatusException;

import java.util.Arrays;
import java.util.Optional;

/** Reads the signed-in account that {@link JwtAuthenticationFilter} attached to the request. */
public final class CurrentUser {

    public static final String ATTRIBUTE = "swiftdrop.auth.user";

    private CurrentUser() {
    }

    public static Optional<AuthUser> find(HttpServletRequest request) {
        Object value = request == null ? null : request.getAttribute(ATTRIBUTE);
        return value instanceof AuthUser user ? Optional.of(user) : Optional.empty();
    }

    /** The account of the request currently being handled on this thread, if any. */
    public static Optional<AuthUser> fromCurrentRequest() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (attributes instanceof ServletRequestAttributes servlet) {
            return find(servlet.getRequest());
        }
        return Optional.empty();
    }

    public static AuthUser require(HttpServletRequest request) {
        return find(request).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Please sign in to continue."));
    }

    public static AuthUser requireRole(HttpServletRequest request, Role... allowed) {
        AuthUser user = require(request);
        if (Arrays.stream(allowed).noneMatch(role -> role == user.role())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Your account cannot use this feature.");
        }
        return user;
    }
}

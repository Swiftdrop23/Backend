package swiftdrop.backend.auth;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Role-based access control for every API area (Member 1).
 *
 * <p>No sign-in on a protected path returns 401; the wrong role returns 403. Paths that are not
 * listed (public tracking, estimates, sign-in, merchant client-credential APIs) are left to their
 * own controllers. Rules are checked from top to bottom; the first matching prefix wins.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 60)
public class RbacFilter extends OncePerRequestFilter {

    record Rule(String prefix, Set<Role> allowed) {
        boolean matches(String path) {
            return path.equals(prefix) || path.startsWith(prefix + "/");
        }
    }

    static final List<Rule> RULES = List.of(
            new Rule("/api/admin", EnumSet.of(Role.ADMIN)),
            new Rule("/api/dispatcher", EnumSet.of(Role.DISPATCHER, Role.ADMIN)),
            new Rule("/api/v1/courier", EnumSet.of(Role.COURIER)),
            new Rule("/api/v1/customer", EnumSet.of(Role.CUSTOMER)),
            new Rule("/api/customer", EnumSet.of(Role.CUSTOMER)),
            new Rule("/api/v1/tracking/history", EnumSet.of(Role.CUSTOMER)),
            new Rule("/api/v1/tracking/parcels", EnumSet.of(Role.CUSTOMER)),
            new Rule("/api/merchant", EnumSet.of(Role.MERCHANT)),
            new Rule("/api/v1/merchant/dashboard", EnumSet.of(Role.MERCHANT)),
            new Rule("/api/v1/merchant/credentials", EnumSet.of(Role.MERCHANT)),
            new Rule("/api/auth/me", EnumSet.allOf(Role.class)),
            new Rule("/api/assistant", EnumSet.allOf(Role.class)));

    private final boolean courierLocalProfile;

    @Autowired
    public RbacFilter(Environment environment) {
        this(environment.acceptsProfiles(Profiles.of("courier-local")));
    }

    RbacFilter(boolean courierLocalProfile) {
        this.courierLocalProfile = courierLocalProfile;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getRequestURI();
        Optional<Rule> rule = RULES.stream().filter(r -> r.matches(path)).findFirst();
        if (rule.isEmpty() || "OPTIONS".equals(request.getMethod())
                || (courierLocalProfile && rule.get().prefix().equals("/api/v1/courier"))) {
            chain.doFilter(request, response);
            return;
        }

        Optional<AuthUser> user = CurrentUser.find(request);
        if (user.isEmpty()) {
            reject(response, 401, "UNAUTHORIZED", "Please sign in to continue.");
            return;
        }
        if (!rule.get().allowed().contains(user.get().role())) {
            reject(response, 403, "FORBIDDEN", "Your account cannot use this feature.");
            return;
        }
        if (!ownsRequestedMerchant(request, path, user.get())) {
            reject(response, 403, "FORBIDDEN", "You can only see your own merchant account.");
            return;
        }
        chain.doFilter(request, response);
    }

    /** A merchant may only pass its own merchantId to the dashboard and API-key endpoints. */
    static boolean ownsRequestedMerchant(HttpServletRequest request, String path, AuthUser user) {
        if (user.role() != Role.MERCHANT || !path.startsWith("/api/v1/merchant/")) {
            return true;
        }
        String requested = request.getParameter("merchantId");
        return requested == null || (user.merchantId() != null && requested.trim().equals(user.merchantId().toString()));
    }

    private static void reject(HttpServletResponse response, int status, String code, String message) throws IOException {
        response.setStatus(status);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType("application/json");
        response.getWriter().write("{\"code\":\"" + code + "\",\"message\":\"" + message + "\"}");
    }
}

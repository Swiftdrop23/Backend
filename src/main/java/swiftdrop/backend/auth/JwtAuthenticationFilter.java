package swiftdrop.backend.auth;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.security.Principal;
import java.util.Optional;

/**
 * Reads "Authorization: Bearer &lt;JWT&gt;" and, when the token is valid, makes the account
 * available to the rest of the app (Member 1):
 * <ul>
 *   <li>{@link CurrentUser#find} / the request attribute {@link CurrentUser#ATTRIBUTE}</li>
 *   <li>{@code request.getUserPrincipal()} returns the account id (used by the courier module)</li>
 *   <li>{@code request.isUserInRole("COURIER")} etc.</li>
 * </ul>
 * Bearer tokens that are not JWTs (merchant API tokens, admin sessions) pass through untouched.
 * This filter never rejects a request; {@link RbacFilter} and the endpoints decide access.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 50)
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private final JwtService jwt;

    public JwtAuthenticationFilter(JwtService jwt) {
        this.jwt = jwt;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Optional<AuthUser> user = bearer(request).filter(JwtService::looksLikeJwt).flatMap(jwt::verify);
        if (user.isEmpty()) {
            chain.doFilter(request, response);
            return;
        }
        AuthUser account = user.get();
        request.setAttribute(CurrentUser.ATTRIBUTE, account);
        chain.doFilter(new HttpServletRequestWrapper(request) {
            @Override
            public Principal getUserPrincipal() {
                return account::id;
            }

            @Override
            public String getRemoteUser() {
                return account.id();
            }

            @Override
            public boolean isUserInRole(String role) {
                return account.role().name().equals(role);
            }
        }, response);
    }

    static Optional<String> bearer(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header == null || !header.startsWith("Bearer ")) {
            return Optional.empty();
        }
        String token = header.substring(7).trim();
        return token.isEmpty() ? Optional.empty() : Optional.of(token);
    }
}

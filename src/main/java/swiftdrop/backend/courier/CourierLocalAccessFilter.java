package swiftdrop.backend.courier;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import java.io.IOException;
import java.security.Principal;
import java.util.Set;

/** Temporary workstation identity only. Never enable courier-local on a deployed service. */
@Component
@Profile("courier-local")
@ConditionalOnProperty(name = "courier.enabled", havingValue = "true")
public class CourierLocalAccessFilter extends OncePerRequestFilter {
    private static final Set<String> LOOPBACK = Set.of("127.0.0.1", "::1", "0:0:0:0:0:0:0:1");
    private static final Set<String> ORIGINS = Set.of("http://localhost:5173", "http://127.0.0.1:5173");
    private final String subject;
    public CourierLocalAccessFilter(@Value("${courier.local-subject:member7-local}") String subject) { this.subject = subject; }

    @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws ServletException, IOException {
        if (!request.getRequestURI().startsWith("/api/v1/courier/")) { chain.doFilter(request, response); return; }
        String origin = request.getHeader("Origin");
        if (!LOOPBACK.contains(request.getRemoteAddr()) || (origin != null && !ORIGINS.contains(origin))) {
            response.sendError(403, "Local courier access is restricted to this computer."); return;
        }
        // Real authentication, when present, remains authoritative.
        if (request.getUserPrincipal() != null) { chain.doFilter(request, response); return; }
        response.setHeader("X-Courier-Access", "local-development");
        chain.doFilter(new HttpServletRequestWrapper(request) {
            @Override public Principal getUserPrincipal() { return () -> subject; }
            @Override public String getRemoteUser() { return subject; }
            @Override public boolean isUserInRole(String role) { return "COURIER".equals(role); }
        }, response);
    }
}

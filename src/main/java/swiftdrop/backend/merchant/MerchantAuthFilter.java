package swiftdrop.backend.merchant;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Optional;

@Component
public class MerchantAuthFilter extends OncePerRequestFilter {

    public static final String MERCHANT_ID_ATTR = "merchantId";

    private final MerchantTokenService tokenService;

    public MerchantAuthFilter(MerchantTokenService tokenService) {
        this.tokenService = tokenService;
    }

    // me filter eka wada karanne orders endpoints walata witharai
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        // CORS preflight carries no Authorization header, so it must reach the CORS handler.
        return "OPTIONS".equals(request.getMethod())
                || !request.getRequestURI().startsWith("/api/v1/merchant/orders");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) {
            Optional<Long> merchantId = tokenService.resolveMerchantId(header.substring(7));
            if (merchantId.isPresent()) {
                request.setAttribute(MERCHANT_ID_ATTR, merchantId.get());
                chain.doFilter(request, response);
                return;
            }
        }
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType("application/json");
        response.getWriter().write("{\"error\":\"Unauthorized\",\"message\":\"Missing or invalid token\"}");
    }
}
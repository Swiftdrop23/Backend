package swiftdrop.backend.common.error;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.validation.FieldError;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.ModelAndView;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Fallback error handler for every /api/** endpoint (Member 10).
 *
 * <p>It runs AFTER the team's scoped {@code *ApiErrors} advices, so a module that already
 * formats its own errors keeps doing so. Everything those advices do not handle is returned
 * in one consistent JSON shape instead of Spring's default error page:
 *
 * <pre>{ "code": "FORBIDDEN", "message": "Merchant account is not approved yet" }</pre>
 *
 * <p>Unexpected exceptions are logged on the server and the client only sees a generic
 * message, so stack traces and internal details never leak.
 */
public class JsonApiErrorResolver implements HandlerExceptionResolver {

    static final String GENERIC_MESSAGE = "Something went wrong. Please try again.";

    private static final Logger log = LoggerFactory.getLogger(JsonApiErrorResolver.class);

    @Override
    public ModelAndView resolveException(HttpServletRequest request, HttpServletResponse response,
                                         Object handler, Exception ex) {
        if (response.isCommitted() || !request.getRequestURI().startsWith("/api/")) {
            return null; // leave non-API requests to Spring's default handling
        }

        HttpStatusCode status;
        String message;
        Map<String, String> fieldErrors = null;

        if (ex instanceof MethodArgumentNotValidException invalid) {
            status = HttpStatus.BAD_REQUEST;
            message = "Some fields are invalid.";
            fieldErrors = new LinkedHashMap<>();
            for (FieldError error : invalid.getBindingResult().getFieldErrors()) {
                fieldErrors.putIfAbsent(error.getField(), error.getDefaultMessage());
            }
        } else if (ex instanceof ResponseStatusException rse) {
            status = rse.getStatusCode();
            message = rse.getReason() != null ? rse.getReason() : reasonPhrase(status);
        } else if (ex instanceof ErrorResponse standard) {
            // Spring MVC errors: 404 unknown path, 405 wrong method, 415, missing parameter...
            status = standard.getStatusCode();
            message = reasonPhrase(status);
        } else {
            status = HttpStatus.INTERNAL_SERVER_ERROR;
            message = GENERIC_MESSAGE;
            log.error("Unhandled error on {} {}", request.getMethod(), request.getRequestURI(), ex);
        }

        if (status.is5xxServerError() && !(ex instanceof ResponseStatusException)) {
            message = GENERIC_MESSAGE;
        }

        try {
            response.setStatus(status.value());
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write(toJson(codeOf(status), message, fieldErrors));
            response.getWriter().flush();
        } catch (IOException writeFailed) {
            log.warn("Could not write API error response", writeFailed);
        }
        return new ModelAndView(); // empty view = handled, nothing more to render
    }

    private static String codeOf(HttpStatusCode status) {
        HttpStatus known = HttpStatus.resolve(status.value());
        return known != null ? known.name() : "ERROR";
    }

    private static String reasonPhrase(HttpStatusCode status) {
        HttpStatus known = HttpStatus.resolve(status.value());
        return known != null ? known.getReasonPhrase() : "Request failed";
    }

    static String toJson(String code, String message, Map<String, String> fieldErrors) {
        StringBuilder json = new StringBuilder("{\"code\":").append(quote(code))
                .append(",\"message\":").append(quote(message));
        if (fieldErrors != null && !fieldErrors.isEmpty()) {
            json.append(",\"fieldErrors\":{");
            boolean first = true;
            for (Map.Entry<String, String> entry : fieldErrors.entrySet()) {
                if (!first) {
                    json.append(',');
                }
                json.append(quote(entry.getKey())).append(':').append(quote(entry.getValue()));
                first = false;
            }
            json.append('}');
        }
        return json.append('}').toString();
    }

    private static String quote(String value) {
        if (value == null) {
            return "null";
        }
        StringBuilder out = new StringBuilder("\"");
        for (char c : value.toCharArray()) {
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.append('"').toString();
    }
}

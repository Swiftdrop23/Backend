package swiftdrop.backend.common.error;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.mvc.method.annotation.ExceptionHandlerExceptionResolver;
import org.springframework.web.servlet.mvc.support.DefaultHandlerExceptionResolver;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class JsonApiErrorResolverTest {

    private final JsonApiErrorResolver resolver = new JsonApiErrorResolver();

    private MockHttpServletResponse resolve(String path, Exception ex) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
        MockHttpServletResponse response = new MockHttpServletResponse();
        ModelAndView result = resolver.resolveException(request, response, null, ex);
        assertNotNull(result, "API errors must be handled");
        return response;
    }

    @Test
    void statusExceptionKeepsItsStatusAndMessage() throws Exception {
        MockHttpServletResponse response = resolve("/api/v1/merchant/credentials",
                new ResponseStatusException(HttpStatus.FORBIDDEN, "Merchant account is not approved yet"));

        assertEquals(403, response.getStatus());
        assertEquals("application/json", response.getContentType().split(";")[0]);
        assertEquals("{\"code\":\"FORBIDDEN\",\"message\":\"Merchant account is not approved yet\"}",
                response.getContentAsString());
    }

    @Test
    void unexpectedErrorsNeverLeakInternalDetails() throws Exception {
        MockHttpServletResponse response = resolve("/api/v1/anything",
                new IllegalStateException("password=secret at db-host"));

        assertEquals(500, response.getStatus());
        assertFalse(response.getContentAsString().contains("secret"));
        assertTrue(response.getContentAsString().contains(JsonApiErrorResolver.GENERIC_MESSAGE));
    }

    @Test
    void standardSpringErrorsKeepTheirStatus() throws Exception {
        MockHttpServletResponse response = resolve("/api/v1/anything",
                new HttpRequestMethodNotSupportedException("DELETE", List.of("GET")));

        assertEquals(405, response.getStatus());
        assertTrue(response.getContentAsString().contains("\"code\":\"METHOD_NOT_ALLOWED\""));
    }

    @Test
    void nonApiRequestsAreLeftToSpring() {
        ModelAndView result = resolver.resolveException(new MockHttpServletRequest("GET", "/actuator/health"),
                new MockHttpServletResponse(), null, new IllegalStateException("boom"));

        assertNull(result);
    }

    @Test
    void jsonIsEscapedSafely() {
        assertEquals("{\"code\":\"BAD_REQUEST\",\"message\":\"say \\\"hi\\\"\",\"fieldErrors\":{\"name\":\"line1\\nline2\"}}",
                JsonApiErrorResolver.toJson("BAD_REQUEST", "say \"hi\"", Map.of("name", "line1\nline2")));
    }

    @Test
    void registeredRightAfterTheTeamsExceptionHandlerAdvices() {
        List<HandlerExceptionResolver> resolvers = new ArrayList<>(List.of(
                new ExceptionHandlerExceptionResolver(), new DefaultHandlerExceptionResolver()));

        new ApiErrorHandlingConfig().extendHandlerExceptionResolvers(resolvers);

        assertInstanceOf(ExceptionHandlerExceptionResolver.class, resolvers.get(0));
        assertInstanceOf(JsonApiErrorResolver.class, resolvers.get(1));
    }
}

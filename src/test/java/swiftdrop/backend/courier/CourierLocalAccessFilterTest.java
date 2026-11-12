package swiftdrop.backend.courier;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.*;
import jakarta.servlet.http.HttpServletRequest;
import static org.junit.jupiter.api.Assertions.*;

class CourierLocalAccessFilterTest {
    MockHttpServletRequest request(String address, String origin) {
        var request = new MockHttpServletRequest("GET", "/api/v1/courier/deliveries");
        request.setRemoteAddr(address);
        if (origin != null) request.addHeader("Origin", origin);
        return request;
    }
    @Test void loopbackGetsOnlyTheFixedDevelopmentIdentity() throws Exception {
        var request = request("127.0.0.1", "http://localhost:5173"); request.addHeader("X-Courier-Id", "someone-else");
        var response = new MockHttpServletResponse(); var chain = new MockFilterChain();
        new CourierLocalAccessFilter("member7-local").doFilter(request, response, chain);
        var wrapped = (HttpServletRequest) chain.getRequest();
        assertEquals("member7-local", wrapped.getUserPrincipal().getName());
        assertTrue(wrapped.isUserInRole("COURIER")); assertFalse(wrapped.isUserInRole("ADMIN"));
    }
    @Test void networkClientsAndForeignOriginsAreRejected() throws Exception {
        for (var request : new MockHttpServletRequest[]{request("192.168.1.10", null), request("127.0.0.1", "https://other.example")}) {
            var response = new MockHttpServletResponse(); var chain = new MockFilterChain();
            new CourierLocalAccessFilter("member7-local").doFilter(request, response, chain);
            assertEquals(403, response.getStatus()); assertNull(chain.getRequest());
        }
    }
    @Test void existingAuthenticatedPrincipalIsPreserved() throws Exception {
        var request = request("127.0.0.1", null); request.setUserPrincipal(() -> "real-courier");
        var chain = new MockFilterChain(); new CourierLocalAccessFilter("member7-local").doFilter(request, new MockHttpServletResponse(), chain);
        assertEquals("real-courier", ((HttpServletRequest) chain.getRequest()).getUserPrincipal().getName());
    }
    @Test void unrelatedRoutesAreNotGivenAnIdentity() throws Exception {
        var request = new MockHttpServletRequest("GET", "/api/parcels"); var chain = new MockFilterChain();
        new CourierLocalAccessFilter("member7-local").doFilter(request, new MockHttpServletResponse(), chain);
        assertNull(((HttpServletRequest) chain.getRequest()).getUserPrincipal());
    }
}

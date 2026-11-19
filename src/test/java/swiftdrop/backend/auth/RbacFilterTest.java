package swiftdrop.backend.auth;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.*;

/** RBAC tests for every role (Member 1). */
class RbacFilterTest {

    private final RbacFilter filter = new RbacFilter(false);

    private MockHttpServletResponse call(String method, String path, AuthUser user, MockFilterChain chain) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        if (user != null) {
            request.setAttribute(CurrentUser.ATTRIBUTE, user);
        }
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, chain);
        return response;
    }

    private static AuthUser as(Role role) {
        return new AuthUser("id-" + role, null, null, role, role == Role.MERCHANT ? 5L : null);
    }

    @ParameterizedTest(name = "{0} on {1} -> {2}")
    @CsvSource({
            "ADMIN,      /api/admin/zones,                     200",
            "CUSTOMER,   /api/admin/zones,                     403",
            "DISPATCHER, /api/admin/users,                     403",
            "DISPATCHER, /api/dispatcher/unassigned-parcels,   200",
            "ADMIN,      /api/dispatcher/workloads,            200",
            "COURIER,    /api/dispatcher/workloads,            403",
            "COURIER,    /api/v1/courier/deliveries,           200",
            "CUSTOMER,   /api/v1/courier/deliveries,           403",
            "CUSTOMER,   /api/v1/customer/delivery-quotes,     200",
            "MERCHANT,   /api/v1/customer/delivery-quotes,     403",
            "CUSTOMER,   /api/customer/notifications,          200",
            "CUSTOMER,   /api/v1/tracking/history,             200",
            "COURIER,    /api/v1/tracking/history,             403",
            "MERCHANT,   /api/merchant/webhooks,               200",
            "CUSTOMER,   /api/merchant/webhooks,               403",
            "MERCHANT,   /api/v1/merchant/dashboard/orders,    200",
            "COURIER,    /api/auth/me,                         200"
    })
    void rolesOnlyReachTheirOwnAreas(Role role, String path, int expected) throws Exception {
        MockFilterChain chain = new MockFilterChain();

        MockHttpServletResponse response = call("GET", path, as(role), chain);

        assertEquals(expected, response.getStatus());
        assertEquals(expected == 200, chain.getRequest() != null);
    }

    @Test
    void protectedPathsNeedASignIn() throws Exception {
        MockFilterChain chain = new MockFilterChain();

        MockHttpServletResponse response = call("GET", "/api/admin/zones", null, chain);

        assertEquals(401, response.getStatus());
        assertTrue(response.getContentAsString().contains("UNAUTHORIZED"));
        assertNull(chain.getRequest());
    }

    @Test
    void publicPathsStayOpen() throws Exception {
        for (String path : new String[]{"/api/auth/login", "/api/v1/tracking/public/SD1", "/api/v1/delivery-estimates",
                "/api/v1/merchant/orders", "/api/v1/merchant/auth/token"}) {
            MockFilterChain chain = new MockFilterChain();
            assertEquals(200, call("POST", path, null, chain).getStatus(), path);
            assertNotNull(chain.getRequest(), path);
        }
    }

    @Test
    void prefixesDoNotMatchLookalikePaths() throws Exception {
        MockFilterChain chain = new MockFilterChain();

        assertEquals(200, call("GET", "/api/administrator-info", null, chain).getStatus());
    }

    @Test
    void merchantsCannotReadAnotherMerchantsDashboard() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/merchant/dashboard/orders");
        request.setAttribute(CurrentUser.ATTRIBUTE, as(Role.MERCHANT));
        request.setParameter("merchantId", "99");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertEquals(403, response.getStatus());
    }

    @Test
    void merchantsCanReadTheirOwnDashboard() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/merchant/dashboard/orders");
        request.setAttribute(CurrentUser.ATTRIBUTE, as(Role.MERCHANT));
        request.setParameter("merchantId", "5");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertEquals(200, response.getStatus());
    }

    @Test
    void courierLocalProfileKeepsTheWorkstationShortcut() throws Exception {
        RbacFilter local = new RbacFilter(true);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        local.doFilter(new MockHttpServletRequest("GET", "/api/v1/courier/deliveries"), response, chain);

        assertEquals(200, response.getStatus());
        assertNotNull(chain.getRequest());
    }
}

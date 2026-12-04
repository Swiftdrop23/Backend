package swiftdrop.backend.courier;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CourierControllerTest {
    @Test void unauthenticatedAndNonCourierRequestsAreDenied() {
        var service = mock(CourierService.class); var controller = new CourierController(service);
        var request = new MockHttpServletRequest();
        assertEquals(401, assertThrows(CourierException.class, () -> controller.get(request, 1)).status().value());
        request.setUserPrincipal(() -> "customer");
        assertEquals(403, assertThrows(CourierException.class, () -> controller.get(request, 1)).status().value());
        verifyNoInteractions(service);
    }
    @Test void identityComesFromPrincipalNotCallerHeader() {
        var service = mock(CourierService.class); var controller = new CourierController(service);
        var request = new MockHttpServletRequest(); request.setUserPrincipal(() -> "courier-a"); request.addUserRole("COURIER");
        request.addHeader("X-Courier-Id", "courier-b"); controller.get(request, 1);
        verify(service).get("courier-a", 1);
    }
}

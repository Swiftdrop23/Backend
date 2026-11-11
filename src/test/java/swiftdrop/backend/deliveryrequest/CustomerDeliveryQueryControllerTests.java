package swiftdrop.backend.deliveryrequest;

import org.junit.jupiter.api.Test;
import swiftdrop.backend.deliveryrequest.api.CustomerDeliveryQueryController;
import swiftdrop.backend.deliveryrequest.api.DeliveryAccess;
import swiftdrop.backend.deliveryrequest.api.DeliveryApiException;
import swiftdrop.backend.parcel.ParcelService;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CustomerDeliveryQueryControllerTests {
    @Test void disabledPersistenceDoesNotReadParcelData() {
        var parcels = mock(ParcelService.class);
        var controller = new CustomerDeliveryQueryController(new DeliveryAccess(
                () -> new CustomerIdentityProvider.Authenticated("test-owner"), false), parcels);
        var failure = assertThrows(DeliveryApiException.class, () -> controller.track("fixture-tracking"));
        assertEquals(503, failure.status);
        verifyNoInteractions(parcels);
    }
}

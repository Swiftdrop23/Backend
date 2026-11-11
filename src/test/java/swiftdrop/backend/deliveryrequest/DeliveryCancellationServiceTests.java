package swiftdrop.backend.deliveryrequest;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import swiftdrop.backend.parcel.ParcelStatus;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DeliveryCancellationServiceTests {
    private final DeliveryCancellationStore store = mock(DeliveryCancellationStore.class);
    private final CustomerIdentityProvider.Authenticated customer = new CustomerIdentityProvider.Authenticated("fixture-owner");

    @Test void disabledPersistenceNeverReachesCancellationStorage() {
        var service = new DeliveryCancellationService(() -> customer, store);
        var controller = new swiftdrop.backend.deliveryrequest.api.DeliveryCancellationController(
                new swiftdrop.backend.deliveryrequest.api.DeliveryAccess(() -> customer, false), service);
        var failure = assertThrows(swiftdrop.backend.deliveryrequest.api.DeliveryApiException.class,
                () -> controller.cancel(new swiftdrop.backend.deliveryrequest.api.DeliveryCancellationController.CancellationRequest("fixture")));
        assertEquals(503, failure.status);
        assertEquals("DELIVERY_UNAVAILABLE", failure.code);
        verifyNoInteractions(store);
    }

    @Test void forwardsOnlyTrustedIdentityAndTrimmedReference() {
        var result = new DeliveryCancellationResult.Cancelled("fixture-tracking");
        when(store.cancelOwned(customer, "fixture-tracking")).thenReturn(result);
        assertSame(result, new DeliveryCancellationService(() -> customer, store).cancel(" fixture-tracking "));
        verify(store).cancelOwned(customer, "fixture-tracking");
    }

    @ParameterizedTest @NullAndEmptySource @ValueSource(strings = {" ", "\t"})
    void rejectsMissingReferenceWithoutPersistence(String tracking) {
        assertInstanceOf(DeliveryCancellationResult.Invalid.class,
                new DeliveryCancellationService(() -> customer, store).cancel(tracking));
        verifyNoInteractions(store);
    }

    @Test void unauthenticatedOrUnavailableIdentityCannotReachPersistence() {
        assertInstanceOf(DeliveryCancellationResult.Unauthenticated.class,
                new DeliveryCancellationService(CustomerIdentityProvider.Unauthenticated::new, store).cancel("fixture"));
        assertInstanceOf(DeliveryCancellationResult.Unavailable.class,
                new DeliveryCancellationService(CustomerIdentityProvider.Unavailable::new, store).cancel("fixture"));
        verifyNoInteractions(store);
    }

    @Test void preservesMissingAndPostPickupDecisions() {
        when(store.cancelOwned(customer, "missing")).thenReturn(new DeliveryCancellationResult.NotFound());
        when(store.cancelOwned(customer, "picked")).thenReturn(new DeliveryCancellationResult.NotCancellable(ParcelStatus.PICKED_UP));
        var service = new DeliveryCancellationService(() -> customer, store);
        assertInstanceOf(DeliveryCancellationResult.NotFound.class, service.cancel("missing"));
        assertEquals(new DeliveryCancellationResult.NotCancellable(ParcelStatus.PICKED_UP), service.cancel("picked"));
    }
}

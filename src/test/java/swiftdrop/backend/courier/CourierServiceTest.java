package swiftdrop.backend.courier;

import org.junit.jupiter.api.*;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.mock.web.MockMultipartFile;
import java.time.LocalDate;
import java.util.UUID;
import java.io.ByteArrayOutputStream;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static swiftdrop.backend.courier.CourierModels.*;

class CourierServiceTest {
    CourierRepository repository;
    ApplicationEventPublisher events;
    CourierService service;
    @BeforeEach void setup() { repository = mock(CourierRepository.class); events = mock(ApplicationEventPublisher.class); service = new CourierService(repository, events); }
    static Delivery delivery(CourierStatus status) {
        return new Delivery(1, 5, "courier-a", "SD-TEST", "Recipient", "Address", null, 2d, "", LocalDate.now(), status, null, null, null, null, null, 2);
    }
    static StatusUpdate update(CourierStatus status, String recipient, String reason, String note, UUID proof) { return new StatusUpdate(status, 2L, recipient, note, reason, proof); }

    @Test void transitionMatrixRejectsSkipsReversalsAndCompletedChanges() {
        for (var from : CourierStatus.values()) for (var to : CourierStatus.values()) {
            boolean expected = (from == CourierStatus.PENDING && to == CourierStatus.PICKED_UP)
                    || (from == CourierStatus.PICKED_UP && to == CourierStatus.IN_TRANSIT)
                    || (from == CourierStatus.IN_TRANSIT && to == CourierStatus.OUT_FOR_DELIVERY)
                    || (from == CourierStatus.OUT_FOR_DELIVERY && (to == CourierStatus.DELIVERED || to == CourierStatus.FAILED));
            assertEquals(expected, from.canMoveTo(to), from + " -> " + to);
        }
    }
    @Test void cannotReadOrUpdateAnotherCouriersDelivery() {
        when(repository.get(eq("courier-b"), eq(1L), anyBoolean())).thenThrow(CourierException.missing());
        assertThrows(CourierException.class, () -> service.get("courier-b", 1));
        assertThrows(CourierException.class, () -> service.update("courier-b", 1, update(CourierStatus.PICKED_UP, null, null, null, null)));
        assertThrows(CourierException.class, () -> service.upload("courier-b", 1, new MockMultipartFile("file", new byte[]{1})));
        assertThrows(CourierException.class, () -> service.proof("courier-b", 1, UUID.randomUUID()));
        verify(repository, never()).save(any(), any(), any()); verify(repository, never()).addProof(anyLong(), any()); verify(repository, never()).proof(anyLong(), any());
    }
    @Test void failureNeedsReasonAndOtherNeedsNote() {
        when(repository.get("courier-a", 1, true)).thenReturn(delivery(CourierStatus.OUT_FOR_DELIVERY));
        assertThrows(CourierException.class, () -> service.update("courier-a", 1, update(CourierStatus.FAILED, null, null, null, null)));
        assertThrows(CourierException.class, () -> service.update("courier-a", 1, update(CourierStatus.FAILED, null, "Other", " ", null)));
        service.update("courier-a", 1, update(CourierStatus.FAILED, null, "Wrong address", null, null));
        verify(repository).save(any(), any(), any());
    }
    @Test void staleRequestCannotSaveOrPublish() {
        when(repository.get("courier-a", 1, true)).thenReturn(delivery(CourierStatus.PENDING));
        assertThrows(CourierException.class, () -> service.update("courier-a", 1, new StatusUpdate(CourierStatus.PICKED_UP, 1L, null, null, null, null)));
        verifyNoInteractions(events); verify(repository, never()).save(any(), any(), any());
    }
    @Test void deliveryNeedsProofAndCannotUseAnotherDeliverysProof() {
        when(repository.get("courier-a", 1, true)).thenReturn(delivery(CourierStatus.OUT_FOR_DELIVERY));
        assertThrows(CourierException.class, () -> service.update("courier-a", 1, update(CourierStatus.DELIVERED, " ", null, null, null)));
        assertThrows(CourierException.class, () -> service.update("courier-a", 1, update(CourierStatus.DELIVERED, null, null, null, UUID.randomUUID())));
        verify(repository, never()).save(any(), any(), any());
    }
    @Test void validUpdateSavesAndPublishesIntegrationEvent() {
        when(repository.get("courier-a", 1, true)).thenReturn(delivery(CourierStatus.PENDING));
        service.update("courier-a", 1, update(CourierStatus.PICKED_UP, null, null, "Collected", null));
        var order = inOrder(repository, events);
        order.verify(repository).get("courier-a", 1, true);
        order.verify(repository).save(any(), any(), any());
        order.verify(events).publishEvent(any(StatusChanged.class));
    }
    @Test void invalidAndOversizedUploadsRejected() {
        when(repository.get("courier-a", 1, true)).thenReturn(delivery(CourierStatus.OUT_FOR_DELIVERY));
        assertThrows(CourierException.class, () -> service.upload("courier-a", 1, new MockMultipartFile("file", "proof.png", "image/png", "not an image".getBytes())));
        assertThrows(CourierException.class, () -> service.upload("courier-a", 1, new MockMultipartFile("file", new byte[5 * 1024 * 1024 + 1])));
        verify(repository, never()).addProof(anyLong(), any());
    }
    @Test void actualPngStoredWithGeneratedIdentifier() throws Exception {
        when(repository.get("courier-a", 1, true)).thenReturn(delivery(CourierStatus.OUT_FOR_DELIVERY));
        var out = new ByteArrayOutputStream(); ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), "png", out);
        UUID id = service.upload("courier-a", 1, new MockMultipartFile("file", "../../proof.exe", "text/plain", out.toByteArray()));
        assertNotNull(id); verify(repository).addProof(eq(1L), argThat(proof -> proof.id().equals(id) && proof.contentType().equals("image/png")));
    }
    @Test void uploadRejectedAfterCompletion() {
        when(repository.get("courier-a", 1, true)).thenReturn(delivery(CourierStatus.DELIVERED));
        assertThrows(CourierException.class, () -> service.upload("courier-a", 1, new MockMultipartFile("file", new byte[]{1})));
    }
    @Test void pickupWaitsForUnpaidCashFee() {
        when(repository.get("courier-a", 1, true)).thenReturn(delivery(CourierStatus.PENDING));
        var guarded = new CourierService(repository, events, parcelId -> java.util.Optional.of("Collect LKR 620.00 in cash and confirm it before pickup."));
        var error = assertThrows(CourierException.class, () -> guarded.update("courier-a", 1, update(CourierStatus.PICKED_UP, null, null, null, null)));
        assertEquals("Collect LKR 620.00 in cash and confirm it before pickup.", error.getMessage());
        verify(repository, never()).save(any(), any(), any());
    }

    @Test void pickupGoesAheadOnceTheFeeIsSettled() {
        when(repository.get("courier-a", 1, true)).thenReturn(delivery(CourierStatus.PENDING));
        when(repository.get("courier-a", 1, false)).thenReturn(delivery(CourierStatus.PICKED_UP));
        var guarded = new CourierService(repository, events, PickupPaymentGuard.NONE);
        guarded.update("courier-a", 1, update(CourierStatus.PICKED_UP, null, null, null, null));
        verify(repository).save(any(), any(), any());
    }

    @Test void deliveryWaitsForUncollectedCashOnDelivery() {
        when(repository.get("courier-a", 1, true)).thenReturn(delivery(CourierStatus.OUT_FOR_DELIVERY));
        var guarded = new CourierService(repository, events, new PickupPaymentGuard() {
            public java.util.Optional<String> blockPickup(long parcelId) { return java.util.Optional.empty(); }
            public java.util.Optional<String> blockDelivery(long parcelId) { return java.util.Optional.of("Collect LKR 4,500.00 cash on delivery."); }
        });
        var error = assertThrows(CourierException.class, () -> guarded.update("courier-a", 1, update(CourierStatus.DELIVERED, "Kamala", null, null, null)));
        assertEquals("Collect LKR 4,500.00 cash on delivery.", error.getMessage());
        verify(repository, never()).save(any(), any(), any());
    }
}

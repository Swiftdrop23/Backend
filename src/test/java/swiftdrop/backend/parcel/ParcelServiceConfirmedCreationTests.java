package swiftdrop.backend.parcel;

import org.junit.jupiter.api.Test;
import swiftdrop.backend.deliveryrequest.DeliveryQuoteRequest;
import swiftdrop.backend.parcel.event.ParcelCreatedEvent;
import swiftdrop.backend.parcel.event.ParcelEventPublisher;
import swiftdrop.backend.pricing.QuoteResult;

import java.math.BigDecimal;
import java.util.Currency;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ParcelServiceConfirmedCreationTests {

    @Test
    void missingSenderProfileDoesNotSavePublishOrGenerateTracking() {
        ParcelRepository repository = mock(ParcelRepository.class);
        ParcelEventPublisher publisher = mock(ParcelEventPublisher.class);
        ConfirmedParcelCreation service = new ParcelService(repository, publisher);
        DeliveryQuoteRequest details = new DeliveryQuoteRequest("Test pickup", "Test drop-off",
                new DeliveryQuoteRequest.ParcelDetails(BigDecimal.ONE,
                        new DeliveryQuoteRequest.DimensionsCm(BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE)));
        ConfirmedParcelCreation.Command command = new ConfirmedParcelCreation.Command("test-quote", "test-customer",
                details, new QuoteResult.Priced(new BigDecimal("2.50"), Currency.getInstance("USD")),
                new swiftdrop.backend.deliveryrequest.DeliveryCreationDetails("Test recipient", "Test phone"));

        assertInstanceOf(ConfirmedParcelCreation.Unavailable.class, service.createConfirmed(command));
        verifyNoInteractions(repository, publisher);
    }

    @Test
    void legacyCreationCannotBypassConfirmation() {
        ParcelRepository repository = mock(ParcelRepository.class);
        ParcelEventPublisher publisher = mock(ParcelEventPublisher.class);
        ParcelService service = new ParcelService(repository, publisher);
        Parcel parcel = Parcel.builder().senderName("Test sender").receiverName("Test recipient")
                .receiverAddress("Test drop-off").status(ParcelStatus.PENDING).build();
        assertThrows(UnsupportedOperationException.class, () -> service.create(parcel));
        verifyNoInteractions(repository, publisher);
    }

    @Test
    void compatibilityCreationIsPendingAndRetainsTheTeamsEventContractOnlyWhileMemberTwoIsOff() {
        ParcelRepository repository = mock(ParcelRepository.class);
        ParcelEventPublisher publisher = mock(ParcelEventPublisher.class);
        ParcelService service = new ParcelService(repository, publisher);
        when(repository.saveAndFlush(any(Parcel.class))).thenAnswer(invocation -> {
            Parcel value = invocation.getArgument(0);
            value.setId(42L);
            return value;
        });
        Parcel saved = service.createLegacy("Fixture sender", "Fixture recipient", "Fixture address");
        assertEquals(ParcelStatus.PENDING, saved.getStatus());
        assertTrue(saved.getTrackingNumber().startsWith("SD-"));
        verify(publisher).publishParcelCreated(new ParcelCreatedEvent(42L, saved.getTrackingNumber(), "Fixture recipient", "Fixture address"));
        clearInvocations(repository, publisher);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "deliveryPersistenceEnabled", true);
        assertThrows(UnsupportedOperationException.class, () -> service.createLegacy("Fixture sender", "Fixture recipient", "Fixture address"));
        verifyNoInteractions(repository, publisher);
    }
}

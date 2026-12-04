package swiftdrop.backend.merchant;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.server.ResponseStatusException;
import swiftdrop.backend.auth.AuthUser;
import swiftdrop.backend.auth.CurrentUser;
import swiftdrop.backend.auth.Role;
import swiftdrop.backend.merchant.registration.Merchant;
import swiftdrop.backend.merchant.registration.MerchantRepository;
import swiftdrop.backend.parcel.Parcel;
import swiftdrop.backend.parcel.ParcelRepository;
import swiftdrop.backend.parcel.ParcelStatus;
import swiftdrop.backend.tracking.StatusHistoryService;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.*;

class MerchantOrderBookingControllerTest {
    private final MerchantOrderRepository orders = mock(MerchantOrderRepository.class);
    private final ParcelRepository parcels = mock(ParcelRepository.class);
    private final MerchantRepository merchants = mock(MerchantRepository.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<StatusHistoryService> history = mock(ObjectProvider.class);
    private final MerchantOrderBookingController controller =
            new MerchantOrderBookingController(orders, parcels, merchants, history);

    private static MockHttpServletRequest signedInAs(Long merchantId) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(CurrentUser.ATTRIBUTE,
                new AuthUser("merchant-" + merchantId, "shop@swiftdrop.test", "Demo Mart", Role.MERCHANT, merchantId));
        return request;
    }

    private static MerchantOrder pendingOrder() {
        MerchantOrder order = new MerchantOrder();
        order.setMerchantId(7L);
        order.setTrackingNumber("SD-ABCDEF1234");
        order.setRecipientName("Kamal Silva");
        order.setDropoffAddress("12 Temple Road, Kandy");
        order.setWeightKg(1.2);
        return order;
    }

    @Test
    void bookingCreatesAParcelInTheShopsName() {
        Merchant merchant = new Merchant();
        merchant.setBusinessName("Demo Mart");
        when(orders.findByIdAndMerchantId(1L, 7L)).thenReturn(Optional.of(pendingOrder()));
        when(merchants.findById(7L)).thenReturn(Optional.of(merchant));
        when(parcels.save(any(Parcel.class))).thenAnswer(inv -> { Parcel p = inv.getArgument(0); p.setId(55L); return p; });

        MerchantOrderController.OrderView view = controller.book(1L, signedInAs(7L));

        assertEquals("CREATED", view.status());
        assertEquals(55L, view.parcelId());
        verify(parcels).save(argThat(p -> "Demo Mart".equals(p.getSenderName())
                && "SD-ABCDEF1234".equals(p.getTrackingNumber()) && p.getStatus() == ParcelStatus.CREATED));
    }

    @Test
    void anOrderCanOnlyBeBookedOnce() {
        MerchantOrder booked = pendingOrder();
        booked.setParcelId(55L);
        when(orders.findByIdAndMerchantId(1L, 7L)).thenReturn(Optional.of(booked));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> controller.book(1L, signedInAs(7L)));
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        verify(parcels, never()).save(any());
    }

    @Test
    void anotherMerchantsOrderIsNotFound() {
        when(orders.findByIdAndMerchantId(1L, 8L)).thenReturn(Optional.empty());

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> controller.book(1L, signedInAs(8L)));
        assertEquals(HttpStatus.NOT_FOUND, ex.getStatusCode());
    }
}

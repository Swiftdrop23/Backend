package swiftdrop.backend.deliveryrequest;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import swiftdrop.backend.deliveryrequest.api.*;
import swiftdrop.backend.parcel.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class LegacyParcelCompatibilityTests {
    @Test
    void legacyPostRetainsCreatedResponseButIgnoresClientOwnedStatusTrackingAndId() throws Exception {
        ParcelService service = mock(ParcelService.class);
        when(service.createLegacy("Sender", "Receiver", "Address")).thenReturn(Parcel.builder()
                .id(42L).trackingNumber("SD-FIXTURE").senderName("Sender").receiverName("Receiver")
                .receiverAddress("Address").status(ParcelStatus.PENDING).build());
        var mvc = MockMvcBuilders.standaloneSetup(new ParcelController(service,
                new DeliveryAccess(() -> new CustomerIdentityProvider.Unavailable(),false)))
                .setControllerAdvice(new DeliveryApiErrors()).build();
        mvc.perform(post("/api/parcels").contentType("application/json").content("""
            {"id":999,"trackingNumber":"CLIENT","status":"DELIVERED","senderName":"Sender","receiverName":"Receiver","receiverAddress":"Address"}
            """)).andExpect(status().isCreated()).andExpect(jsonPath("$.id").value(42))
                .andExpect(jsonPath("$.status").value("PENDING")).andExpect(jsonPath("$.trackingNumber").value("SD-FIXTURE"));
        verify(service).createLegacy("Sender", "Receiver", "Address");
    }
}

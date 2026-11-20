package swiftdrop.backend.merchant.registration;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import swiftdrop.backend.auth.AuthUser;
import swiftdrop.backend.auth.CurrentUser;
import swiftdrop.backend.auth.Role;

import java.time.Instant;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class MerchantProfileControllerTest {
    private final MerchantRepository repository = mock(MerchantRepository.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new MerchantProfileController(repository)).build();
    private static final AuthUser MERCHANT =
            new AuthUser("merchant-7", "shop@swiftdrop.test", "Demo Mart", Role.MERCHANT, 7L);

    private static Merchant merchant() {
        Merchant m = new Merchant();
        m.setBusinessName("Demo Mart");
        m.setRegistrationNo("PV00012345");
        m.setContactName("Demo Merchant");
        m.setEmail("shop@swiftdrop.test");
        m.setPhone("0775678901");
        m.setAddress("25 Galle Road, Colombo 03");
        m.setPasswordHash("hash");
        m.setStatus(MerchantStatus.APPROVED);
        m.setSubmittedAt(Instant.parse("2026-11-20T18:48:00Z"));
        return m;
    }

    @Test void merchantSeesOwnBusinessProfileWithoutPassword() throws Exception {
        when(repository.findById(7L)).thenReturn(Optional.of(merchant()));
        mvc.perform(get("/api/merchant/profile").requestAttr(CurrentUser.ATTRIBUTE, MERCHANT))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.businessName").value("Demo Mart"))
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.passwordHash").doesNotExist());
    }

    @Test void merchantUpdatesContactPhoneAndAddress() throws Exception {
        when(repository.findById(7L)).thenReturn(Optional.of(merchant()));
        when(repository.save(any(Merchant.class))).thenAnswer(inv -> inv.getArgument(0));
        mvc.perform(put("/api/merchant/profile").requestAttr(CurrentUser.ATTRIBUTE, MERCHANT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"contactName\":\"Nimal\",\"phone\":\"077 111 2222\",\"address\":\"1 Lake Road, Kandy\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.contactName").value("Nimal"))
                .andExpect(jsonPath("$.phone").value("0771112222"))
                .andExpect(jsonPath("$.businessName").value("Demo Mart"));
    }

    @Test void invalidPhoneIsRejectedWithFieldError() throws Exception {
        when(repository.findById(7L)).thenReturn(Optional.of(merchant()));
        mvc.perform(put("/api/merchant/profile").requestAttr(CurrentUser.ATTRIBUTE, MERCHANT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"contactName\":\"Nimal\",\"phone\":\"123\",\"address\":\"Kandy\"}"))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.fieldErrors.phone").exists());
        verify(repository, never()).save(any());
    }
}

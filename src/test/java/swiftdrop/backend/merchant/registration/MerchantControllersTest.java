package swiftdrop.backend.merchant.registration;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Checks the HTTP contract the frontend (src/api/auth.ts, src/api/merchants.ts) relies on. */
class MerchantControllersTest {

    private final MerchantRegistrationService service = mock(MerchantRegistrationService.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders
                .standaloneSetup(new MerchantRegistrationController(service), new MerchantAdminController(service))
                .setControllerAdvice(new MerchantApiErrors())
                .build();
    }

    private static Merchant merchant(long id, MerchantStatus status) {
        Merchant m = new Merchant();
        m.setId(id);
        m.setBusinessName("Lanka Gifts");
        m.setRegistrationNo("PV-10001");
        m.setContactName("Nimal Perera");
        m.setEmail("gifts@example.com");
        m.setPhone("0771234567");
        m.setAddress("12 Main Street, Colombo");
        m.setPasswordHash("secret-hash");
        m.setStatus(status);
        m.setSubmittedAt(Instant.parse("2026-11-18T09:20:00Z"));
        return m;
    }

    private static final String REGISTER_BODY = """
            {"businessName":"Lanka Gifts","registrationNo":"PV-10001","contactName":"Nimal Perera",
             "email":"gifts@example.com","phone":"0771234567","address":"12 Main Street, Colombo","password":"secret123"}
            """;

    @Test
    void registerReturnsCreatedPendingApplication() throws Exception {
        when(service.register(any())).thenReturn(merchant(5, MerchantStatus.PENDING));

        mvc.perform(post("/api/auth/register/merchant").contentType(MediaType.APPLICATION_JSON).content(REGISTER_BODY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ok").value(true))
                .andExpect(jsonPath("$.id").value("5"))
                .andExpect(jsonPath("$.status").value("PENDING"));
    }

    @Test
    void registerValidationErrorReturnsFieldErrors() throws Exception {
        when(service.register(any())).thenThrow(MerchantApiException.validation(Map.of("email", "Enter a valid email address.")));

        mvc.perform(post("/api/auth/register/merchant").contentType(MediaType.APPLICATION_JSON).content(REGISTER_BODY))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.fieldErrors.email").value("Enter a valid email address."));
    }

    @Test
    void registerDuplicateReturnsConflictMessage() throws Exception {
        when(service.register(any())).thenThrow(MerchantApiException.conflict("A merchant with this email is already registered."));

        mvc.perform(post("/api/auth/register/merchant").contentType(MediaType.APPLICATION_JSON).content(REGISTER_BODY))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("A merchant with this email is already registered."));
    }

    @Test
    void registerRejectsMalformedJson() throws Exception {
        mvc.perform(post("/api/auth/register/merchant").contentType(MediaType.APPLICATION_JSON).content("{not json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
    }

    @Test
    void listReturnsApplicationsForRequestedStatusWithoutPasswordHash() throws Exception {
        when(service.list(MerchantStatus.APPROVED)).thenReturn(List.of(merchant(5, MerchantStatus.APPROVED)));

        mvc.perform(get("/api/admin/merchants").param("status", "APPROVED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value("5"))
                .andExpect(jsonPath("$[0].status").value("APPROVED"))
                .andExpect(jsonPath("$[0].contactName").value("Nimal Perera"))
                .andExpect(jsonPath("$[0].submittedAt").value("2026-11-18T09:20:00Z"))
                .andExpect(jsonPath("$[0].passwordHash").doesNotExist());
    }

    @Test
    void listDefaultsToPending() throws Exception {
        when(service.list(MerchantStatus.PENDING)).thenReturn(List.of());

        mvc.perform(get("/api/admin/merchants")).andExpect(status().isOk());

        verify(service).list(MerchantStatus.PENDING);
    }

    @Test
    void listRejectsUnknownStatus() throws Exception {
        mvc.perform(get("/api/admin/merchants").param("status", "MAYBE"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void approveReturnsUpdatedApplication() throws Exception {
        when(service.approve(5L, MerchantAdminController.REVIEWER)).thenReturn(merchant(5, MerchantStatus.APPROVED));

        mvc.perform(post("/api/admin/merchants/5/approve"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"));
    }

    @Test
    void approveUnknownApplicationReturns404() throws Exception {
        when(service.approve(eq(99L), any())).thenThrow(MerchantApiException.notFound());

        mvc.perform(post("/api/admin/merchants/99/approve"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("MERCHANT_NOT_FOUND"));
    }

    @Test
    void rejectPassesReasonAndReturnsRejectedApplication() throws Exception {
        Merchant rejected = merchant(5, MerchantStatus.REJECTED);
        rejected.setRejectionReason("Invalid registration number");
        when(service.reject(5L, "Invalid registration number", MerchantAdminController.REVIEWER)).thenReturn(rejected);

        mvc.perform(post("/api/admin/merchants/5/reject").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Invalid registration number\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"))
                .andExpect(jsonPath("$.rejectionReason").value("Invalid registration number"));
    }

    @Test
    void rejectWithoutReasonReturnsFieldError() throws Exception {
        when(service.reject(eq(5L), any(), any()))
                .thenThrow(MerchantApiException.validation(Map.of("reason", "A rejection reason is required.")));

        mvc.perform(post("/api/admin/merchants/5/reject").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.fieldErrors.reason").value("A rejection reason is required."));
    }
}

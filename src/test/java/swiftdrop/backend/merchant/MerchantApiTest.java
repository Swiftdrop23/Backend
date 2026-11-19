package swiftdrop.backend.merchant;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.server.ResponseStatusException;
import swiftdrop.backend.merchant.registration.MerchantRegistrationService;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

class MerchantApiTest {

    private final ApiKeyService apiKeyService = mock(ApiKeyService.class);
    private final MerchantRegistrationService registrationService = mock(MerchantRegistrationService.class);
    private final MerchantTokenService tokenService = new MerchantTokenService(apiKeyService, registrationService);

    @BeforeEach
    void approvedByDefault() {
        when(registrationService.canUseMerchantApi(anyLong())).thenReturn(true);
    }

    private String issueTokenForMerchant(Long merchantId) {
        ApiCredential credential = new ApiCredential();
        credential.setMerchantId(merchantId);
        when(apiKeyService.verify("cid", "secret")).thenReturn(Optional.of(credential));
        return tokenService.issue("cid", "secret").orElseThrow().accessToken();
    }

    // ---- client-credentials auth ----

    @Test
    void validCredentialsIssueBearerToken() {
        ApiCredential credential = new ApiCredential();
        credential.setMerchantId(5L);
        when(apiKeyService.verify("cid", "secret")).thenReturn(Optional.of(credential));

        MerchantTokenService.IssuedToken token = tokenService.issue("cid", "secret").orElseThrow();

        assertEquals("Bearer", token.tokenType());
        assertEquals(3600, token.expiresIn());
        assertEquals(Optional.of(5L), tokenService.resolveMerchantId(token.accessToken()));
    }

    @Test
    void invalidCredentialsIssueNoToken() {
        when(apiKeyService.verify("cid", "bad")).thenReturn(Optional.empty());

        assertTrue(tokenService.issue("cid", "bad").isEmpty());
    }

    @Test
    void unknownTokenIsRejected() {
        assertTrue(tokenService.resolveMerchantId("not-a-real-token").isEmpty());
    }

    @Test
    void unapprovedMerchantGetsNoTokenEvenWithValidCredentials() {
        ApiCredential credential = new ApiCredential();
        credential.setMerchantId(11L);
        when(apiKeyService.verify("cid", "secret")).thenReturn(Optional.of(credential));
        when(registrationService.canUseMerchantApi(11L)).thenReturn(false);

        assertTrue(tokenService.issue("cid", "secret").isEmpty());
    }

    // ---- API key generation ----

    @Test
    void unapprovedMerchantCannotCreateApiKey() {
        when(registrationService.canUseMerchantApi(12L)).thenReturn(false);
        ApiKeyController controller = new ApiKeyController(apiKeyService, registrationService);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> controller.create(new ApiKeyController.CreateRequest(12L)));

        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        verify(apiKeyService, never()).generate(anyLong());
    }

    @Test
    void approvedMerchantCanCreateApiKey() {
        ApiKeyController controller = new ApiKeyController(apiKeyService, registrationService);

        controller.create(new ApiKeyController.CreateRequest(13L));

        verify(apiKeyService).generate(13L);
    }

    // ---- auth filter ----

    @Test
    void filterRejectsRequestWithoutToken() throws Exception {
        MerchantAuthFilter filter = new MerchantAuthFilter(tokenService);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/merchant/orders");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertEquals(401, response.getStatus());
        assertNull(chain.getRequest());
    }

    @Test
    void filterAllowsValidTokenAndSetsMerchantId() throws Exception {
        String token = issueTokenForMerchant(7L);
        MerchantAuthFilter filter = new MerchantAuthFilter(tokenService);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/merchant/orders");
        request.addHeader("Authorization", "Bearer " + token);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertEquals(200, response.getStatus());
        assertEquals(7L, request.getAttribute(MerchantAuthFilter.MERCHANT_ID_ATTR));
        assertNotNull(chain.getRequest());
    }

    // ---- order creation API ----

    @Test
    void createOrderUsesMerchantIdFromTokenNotFromBody() {
        MerchantOrderRepository orders = mock(MerchantOrderRepository.class);
        MerchantOrderController controller = new MerchantOrderController(orders);

        MerchantOrderController.OrderView view = controller.create(9L,
                new MerchantOrderController.CreateOrderRequest("ORD-001", "Nimal", "Colombo 07", 2.0));

        ArgumentCaptor<MerchantOrder> captor = ArgumentCaptor.forClass(MerchantOrder.class);
        verify(orders).save(captor.capture());
        assertEquals(9L, captor.getValue().getMerchantId());
        assertEquals("ORD-001", captor.getValue().getExternalReference());
        assertEquals("Nimal", captor.getValue().getRecipientName());
        assertEquals("PENDING", view.status());
        assertNotNull(view.trackingNumber());
    }

    @Test
    void listOrdersReturnsOnlyThatMerchantsOrders() {
        MerchantOrderRepository orders = mock(MerchantOrderRepository.class);
        MerchantOrder order = new MerchantOrder();
        order.setMerchantId(9L);
        order.setExternalReference("ORD-001");
        when(orders.findByMerchantIdOrderByCreatedAtDesc(9L)).thenReturn(List.of(order));
        MerchantOrderController controller = new MerchantOrderController(orders);

        List<MerchantOrderController.OrderView> result = controller.list(9L);

        assertEquals(1, result.size());
        assertEquals("ORD-001", result.get(0).externalReference());
        verify(orders).findByMerchantIdOrderByCreatedAtDesc(9L);
    }

    @Test
    void getOrderOfAnotherMerchantReturnsNotFound() {
        MerchantOrderRepository orders = mock(MerchantOrderRepository.class);
        when(orders.findByIdAndMerchantId(1L, 9L)).thenReturn(Optional.empty());
        MerchantOrderController controller = new MerchantOrderController(orders);

        assertThrows(ResponseStatusException.class, () -> controller.get(9L, 1L));
    }
}

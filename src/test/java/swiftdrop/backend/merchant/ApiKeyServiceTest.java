package swiftdrop.backend.merchant;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ApiKeyServiceTest {

    private final ApiCredentialRepository repository = mock(ApiCredentialRepository.class);
    private final ApiKeyService service = new ApiKeyService(repository);

    private ApiCredential savedCredential(ApiKeyService.GeneratedCredential generated) {
        ArgumentCaptor<ApiCredential> captor = ArgumentCaptor.forClass(ApiCredential.class);
        verify(repository).save(captor.capture());
        when(repository.findByClientId(generated.clientId()))
                .thenReturn(Optional.of(captor.getValue()));
        return captor.getValue();
    }

    @Test
    void generateStoresHashAndNotThePlainSecret() {
        ApiKeyService.GeneratedCredential generated = service.generate(1L);
        ApiCredential saved = savedCredential(generated);

        assertEquals(1L, saved.getMerchantId());
        assertEquals(generated.clientId(), saved.getClientId());
        assertNotEquals(generated.clientSecret(), saved.getClientSecretHash());
        assertEquals(64, saved.getClientSecretHash().length());
        assertTrue(saved.isActive());
    }

    @Test
    void verifyAcceptsCorrectSecret() {
        ApiKeyService.GeneratedCredential generated = service.generate(1L);
        savedCredential(generated);

        assertTrue(service.verify(generated.clientId(), generated.clientSecret()).isPresent());
    }

    @Test
    void verifyRejectsWrongSecret() {
        ApiKeyService.GeneratedCredential generated = service.generate(1L);
        savedCredential(generated);

        assertTrue(service.verify(generated.clientId(), "wrong-secret").isEmpty());
    }

    @Test
    void verifyRejectsUnknownClientId() {
        when(repository.findByClientId("nope")).thenReturn(Optional.empty());

        assertTrue(service.verify("nope", "anything").isEmpty());
    }

    @Test
    void verifyRejectsRevokedCredential() {
        ApiKeyService.GeneratedCredential generated = service.generate(1L);
        ApiCredential saved = savedCredential(generated);
        saved.setActive(false);

        assertTrue(service.verify(generated.clientId(), generated.clientSecret()).isEmpty());
    }

    @Test
    void revokeDeactivatesCredential() {
        ApiCredential credential = new ApiCredential();
        when(repository.findById(1L)).thenReturn(Optional.of(credential));

        assertTrue(service.revoke(1L));
        assertFalse(credential.isActive());
    }

    @Test
    void revokeReturnsFalseWhenNotFound() {
        when(repository.findById(99L)).thenReturn(Optional.empty());

        assertFalse(service.revoke(99L));
    }
}
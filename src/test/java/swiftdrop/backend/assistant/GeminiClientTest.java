package swiftdrop.backend.assistant;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GeminiClientTest {

    @Test
    void parsesModelListInOrderWithoutDuplicates() {
        assertThat(GeminiClient.parseModels(" models/gemini-a , gemini-b,gemini-a,, "))
                .containsExactly("gemini-a", "gemini-b");
        assertThat(GeminiClient.parseModels("")).isNotEmpty().first().isEqualTo("gemini-3.5-flash-lite");
    }

    @Test
    void retiredOrBusyModelsFallThroughButBadRequestsDoNot() {
        assertThat(GeminiClient.tryNextModel(404)).isTrue();
        assertThat(GeminiClient.tryNextModel(503)).isTrue();
        assertThat(GeminiClient.tryNextModel(429)).isTrue();
        assertThat(GeminiClient.tryNextModel(400)).isFalse();
        assertThat(GeminiClient.tryNextModel(403)).isFalse();
    }

    @Test
    void missingKeyMeansNotConfigured() {
        GeminiClient client = new GeminiClient("", "gemini-x", "http://localhost:1");
        assertThat(client.configured()).isFalse();
        assertThatThrownBy(() -> client.generate(Map.of())).isInstanceOf(ResponseStatusException.class);
    }
}

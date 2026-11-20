package swiftdrop.backend.assistant;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.web.server.ResponseStatusException;
import swiftdrop.backend.auth.AuthUser;
import swiftdrop.backend.auth.Role;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AssistantServiceTest {

    private final GeminiClient gemini = mock(GeminiClient.class);
    private final AssistantTools tools = mock(AssistantTools.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC);
    private final AssistantService service = new AssistantService(gemini, tools, clock);
    private final AuthUser customer = new AuthUser("5", "customer@swiftdrop.test", "Demo Customer", Role.CUSTOMER, null);

    private static Map<String, Object> modelSays(Map<String, Object> part) {
        return Map.of("candidates", List.of(Map.of("content", Map.of("role", "model", "parts", List.of(part)))));
    }

    private static List<AssistantService.ChatMessage> ask(String text) {
        return List.of(new AssistantService.ChatMessage("user", text));
    }

    @Test
    void returnsPlainTextAnswers() {
        when(gemini.generate(anyMap())).thenReturn(modelSays(Map.of("text", "Hello! How can I help?")));

        AssistantService.ChatReply reply = service.chat(customer, ask("hi"));

        assertThat(reply.reply()).isEqualTo("Hello! How can I help?");
        assertThat(reply.toolsUsed()).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void runsRequestedToolAndSendsResultBack() {
        Map<String, Object> call = Map.of("functionCall", Map.of("name", AssistantTools.ESTIMATE,
                "args", Map.of("pickup", "Colombo 03", "dropoff", "Kadawatha", "weightKg", 1.5)));
        when(gemini.generate(anyMap()))
                .thenReturn(modelSays(call))
                .thenReturn(modelSays(Map.of("text", "It costs about LKR 475.00.")));
        when(tools.execute(eq(AssistantTools.ESTIMATE), anyMap(), eq(customer)))
                .thenReturn(Map.of("supported", true, "fee", "475.00", "currency", "LKR"));

        AssistantService.ChatReply reply = service.chat(customer, ask("How much from Colombo 03 to Kadawatha for 1.5kg?"));

        assertThat(reply.reply()).contains("475.00");
        assertThat(reply.toolsUsed()).containsExactly(AssistantTools.ESTIMATE);
        ArgumentCaptor<Map<String, Object>> sent = ArgumentCaptor.forClass(Map.class);
        verify(gemini, times(2)).generate(sent.capture());
        List<Map<String, Object>> contents = (List<Map<String, Object>>) sent.getAllValues().get(1).get("contents");
        // user question, model function call, tool result
        assertThat(contents).hasSize(3);
        assertThat(contents.get(1).get("role")).isEqualTo("model");
        assertThat(contents.get(2).toString()).contains("functionResponse").contains("475.00");
    }

    @Test
    void stopsAfterTooManyToolRounds() {
        Map<String, Object> call = Map.of("functionCall", Map.of("name", AssistantTools.AREAS, "args", Map.of()));
        when(gemini.generate(anyMap())).thenReturn(modelSays(call));
        when(tools.execute(any(), anyMap(), any())).thenReturn(Map.of("zones", List.of()));

        AssistantService.ChatReply reply = service.chat(customer, ask("areas?"));

        assertThat(reply.reply()).isNotBlank();
        verify(gemini, times(AssistantService.MAX_TOOL_ROUNDS + 1)).generate(anyMap());
    }

    @Test
    void rejectsEmptyAndOverlongMessages() {
        assertThatThrownBy(() -> service.chat(customer, List.of())).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.chat(customer, ask("x".repeat(AssistantService.MAX_MESSAGE_LENGTH + 1))))
                .isInstanceOf(ResponseStatusException.class);
        verify(gemini, never()).generate(anyMap());
    }

    @Test
    void conversationMustEndWithUserQuestionAndStartWithUser() {
        List<Map<String, Object>> contents = AssistantService.toContents(List.of(
                new AssistantService.ChatMessage("assistant", "Hi, I am the SwiftDrop assistant."),
                new AssistantService.ChatMessage("user", "Track SD-1"),
                new AssistantService.ChatMessage("assistant", "It is delivered."),
                new AssistantService.ChatMessage("user", "Thanks")));

        assertThat(contents).hasSize(3);
        assertThat(contents.getFirst().get("role")).isEqualTo("user");
        assertThat(contents.get(1).get("role")).isEqualTo("model");

        assertThatThrownBy(() -> AssistantService.toContents(List.of(
                new AssistantService.ChatMessage("user", "hi"),
                new AssistantService.ChatMessage("assistant", "hello"))))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void limitsRequestsPerUser() {
        when(gemini.generate(anyMap())).thenReturn(modelSays(Map.of("text", "ok")));
        for (int i = 0; i < AssistantService.REQUESTS_PER_MINUTE; i++) service.chat(customer, ask("hi " + i));

        assertThatThrownBy(() -> service.chat(customer, ask("one more")))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("too quickly");
    }

    @Test
    void systemPromptNamesUserAndRole() {
        String prompt = AssistantService.systemPrompt(customer);
        assertThat(prompt).contains("Demo Customer").contains("CUSTOMER").contains("Never guess");
    }

    @Test
    void ignoresThoughtText() {
        List<Object> parts = new ArrayList<>();
        parts.add(Map.of("text", "internal reasoning", "thought", true));
        parts.add(Map.of("text", "Final answer"));
        when(gemini.generate(anyMap())).thenReturn(Map.of("candidates",
                List.of(Map.of("content", Map.of("role", "model", "parts", parts)))));

        assertThat(service.chat(customer, ask("hi")).reply()).isEqualTo("Final answer");
    }
}

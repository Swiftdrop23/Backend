package swiftdrop.backend.assistant;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import swiftdrop.backend.auth.CurrentUser;

import java.util.List;
import java.util.Map;

/** AI Delivery Assistant API. RbacFilter lets any signed-in role use /api/assistant. */
@RestController
@RequestMapping("/api/assistant")
public class AssistantController {

    public record ChatRequest(List<AssistantService.ChatMessage> messages) {}

    private final AssistantService assistant;
    private final GeminiClient gemini;

    public AssistantController(AssistantService assistant, GeminiClient gemini) {
        this.assistant = assistant;
        this.gemini = gemini;
    }

    @GetMapping("/status")
    public Map<String, Object> status(HttpServletRequest request) {
        CurrentUser.require(request);
        return Map.of("available", gemini.configured());
    }

    @PostMapping("/chat")
    public AssistantService.ChatReply chat(@RequestBody ChatRequest body, HttpServletRequest request) {
        return assistant.chat(CurrentUser.require(request), body == null ? null : body.messages());
    }
}

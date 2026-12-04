package swiftdrop.backend.assistant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Thin client for the Gemini generateContent API. The API key stays on the server: it is read from
 * GEMINI_API_KEY (local.properties or the environment) and is never sent to the browser or logged.
 */
@Component
public class GeminiClient {

    private static final Logger log = LoggerFactory.getLogger(GeminiClient.class);

    static final String DEFAULT_MODELS = "gemini-3.5-flash-lite,gemini-3.1-flash-lite,gemini-3.5-flash,gemini-flash-latest";

    private final String apiKey;
    private final List<String> models;
    private final RestClient http;

    public GeminiClient(@Value("${swiftdrop.assistant.gemini-api-key:}") String apiKey,
                        @Value("${swiftdrop.assistant.model:" + DEFAULT_MODELS + "}") String model,
                        @Value("${swiftdrop.assistant.base-url:https://generativelanguage.googleapis.com/v1beta}") String baseUrl) {
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.models = parseModels(model);
        SimpleClientHttpRequestFactory timeouts = new SimpleClientHttpRequestFactory();
        timeouts.setConnectTimeout(Duration.ofSeconds(10));
        timeouts.setReadTimeout(Duration.ofSeconds(90));
        this.http = RestClient.builder().baseUrl(baseUrl).requestFactory(timeouts).build();
    }

    public boolean configured() {
        return !apiKey.isEmpty();
    }

    /** Models to try in order. A model that is retired (404) or overloaded (503/429) falls through to the next. */
    public List<String> models() {
        return models;
    }

    static List<String> parseModels(String value) {
        List<String> parsed = new ArrayList<>();
        for (String item : (value == null ? "" : value).split(",")) {
            String name = item.trim();
            if (name.startsWith("models/")) name = name.substring("models/".length());
            if (!name.isEmpty() && !parsed.contains(name)) parsed.add(name);
        }
        if (parsed.isEmpty()) return parseModels(DEFAULT_MODELS);
        return List.copyOf(parsed);
    }

    static boolean tryNextModel(int status) {
        return status == 404 || status == 429 || status == 500 || status == 503 || status == 504;
    }

    /** Sends one generateContent request and returns the parsed JSON response. */
    @SuppressWarnings("unchecked")
    public Map<String, Object> generate(Map<String, Object> body) {
        if (!configured()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "The AI assistant is not configured. Ask the administrator to set GEMINI_API_KEY.");
        }
        int lastStatus = 0;
        for (String model : models) {
            try {
                Map<String, Object> response = http.post()
                        .uri("/models/{model}:generateContent", model)
                        .header("x-goog-api-key", apiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(body)
                        .retrieve()
                        .body(Map.class);
                return response == null ? Map.of() : response;
            } catch (RestClientResponseException ex) {
                lastStatus = ex.getStatusCode().value();
                // Log only the status: the response body can echo request details.
                log.warn("Gemini model {} failed with HTTP {}", model, lastStatus);
                if (!tryNextModel(lastStatus)) break;
            } catch (RestClientException ex) {
                // Timeouts, dropped connections or unreadable responses: try the next model.
                Throwable root = ex;
                while (root.getCause() != null && root.getCause() != root) root = root.getCause();
                String detail = root.getMessage() == null ? "" : root.getMessage();
                if (detail.length() > 200) detail = detail.substring(0, 200);
                log.warn("Gemini model {} request failed: {} ({}: {})", model, ex.getClass().getSimpleName(),
                        root.getClass().getSimpleName(), detail);
                lastStatus = -1;
            }
        }
        if (lastStatus == -1) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                    "The assistant could not be reached. Please try again.");
        }
        if (lastStatus == 429 || lastStatus == 503) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                    "The assistant is busy right now. Please try again in a minute.");
        }
        throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                "The assistant could not answer right now. Please try again.");
    }
}

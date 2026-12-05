package swiftdrop.backend.shared.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.ArrayList;
import java.util.List;

@Configuration
@Profile("!worker")
public class CorsConfig {

    private static final List<String> LOCAL_ORIGINS = List.of(
            "http://localhost:5173", "http://localhost:3000", "http://127.0.0.1:5173");

    /** Comma-separated deployed origins, e.g. https://swiftdrop.netlify.app */
    @Value("${swiftdrop.cors.allowed-origins:}")
    private String configuredOrigins;

    @Bean
    public WebMvcConfigurer corsConfigurer() {
        List<String> origins = new ArrayList<>(LOCAL_ORIGINS);
        for (String origin : configuredOrigins.split(",")) {
            String trimmed = origin.trim();
            if (!trimmed.isEmpty() && !origins.contains(trimmed)) {
                origins.add(trimmed);
            }
        }
        String[] allowed = origins.toArray(new String[0]);

        return new WebMvcConfigurer() {
            @Override
            public void addCorsMappings(CorsRegistry registry) {
                registry.addMapping("/api/**")
                        .allowedOrigins(allowed)
                        .allowedMethods("GET", "POST", "PUT", "DELETE", "PATCH", "OPTIONS")
                        .allowedHeaders("*")
                        // The delivery quote and confirmation calls send credentials: "include",
                        // so the browser drops the response unless this is allowed explicitly.
                        .allowCredentials(true);
            }
        };
    }
}

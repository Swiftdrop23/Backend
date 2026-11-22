package swiftdrop.backend.shared.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

import java.util.List;

/**
 * OpenAPI 3 description of the SwiftDrop API, served at /v3/api-docs and browsable
 * at /swagger-ui.html. The worker process serves no HTTP, so this is web-profile only.
 */
@Configuration
@Profile("!worker")
public class OpenApiConfig {

    @Bean
    public OpenAPI swiftDropOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("SwiftDrop API")
                        .version("v1")
                        .description("""
                                Parcel Delivery & Courier Management System.

                                Most endpoints need a bearer token from POST /api/auth/login. Merchant
                                systems use client credentials instead: POST /api/v1/merchant/auth/token.
                                Public tracking under /api/v1/tracking/public needs no token."""))
                .servers(List.of(new Server().url("/").description("This server")))
                .components(new Components()
                        .addSecuritySchemes("bearerAuth", new SecurityScheme()
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .bearerFormat("JWT")
                                .description("Paste the access token returned by the login endpoint.")));
    }
}

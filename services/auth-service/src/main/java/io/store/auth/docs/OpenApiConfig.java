package io.store.auth.docs;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityScheme;

/**
 * Describes the Auth API for OpenAPI / Swagger UI. The "bearerAuth" scheme lets you paste an access token into
 * the "Authorize" button of Swagger UI and try the protected endpoints.
 */
@Configuration
public class OpenApiConfig {

    public static final String BEARER = "bearerAuth";

    @Bean
    public OpenAPI authOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("store.io Auth API")
                        .version("v1")
                        .description("Registration, login, token refresh, logout and role-protected endpoints. "
                                + "Errors use RFC 7807 problem details (application/problem+json)."))
                .components(new Components().addSecuritySchemes(BEARER, new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat("JWT")
                        .description("Access token (RS256, 15 minutes) from POST /api/v1/auth/login.")));
    }
}

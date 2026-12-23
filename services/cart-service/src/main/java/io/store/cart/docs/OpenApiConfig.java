package io.store.cart.docs;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityScheme;

/**
 * Describes the Cart API for OpenAPI / Swagger UI. The "bearerAuth" scheme lets you paste a CUSTOMER access
 * token into the "Authorize" button of Swagger UI and try the cart endpoints.
 */
@Configuration
public class OpenApiConfig {

    public static final String BEARER = "bearerAuth";
    public static final String INTERNAL_KEY = "internalKey";

    @Bean
    public OpenAPI cartOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("store.io Cart API")
                        .version("v1")
                        .description("The signed-in customer's shopping cart, plus internal access for the Order service. "
                                + "The cart stores product ids and quantities; names, prices and stock come from "
                                + "Catalog and totals are computed here (LKR). "
                                + "Errors use RFC 7807 problem details (application/problem+json)."))
                .components(new Components()
                        .addSecuritySchemes(INTERNAL_KEY, new SecurityScheme()
                                .type(SecurityScheme.Type.APIKEY)
                                .in(SecurityScheme.In.HEADER)
                                .name("X-Internal-Key")
                                .description("Shared secret for service-to-service calls (INTERNAL_API_KEY). "
                                        + "Used by the Order service, never by browsers."))
                        .addSecuritySchemes(BEARER, new SecurityScheme()
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .bearerFormat("JWT")
                                .description("Access token (RS256, 15 minutes) from Auth's POST /api/v1/auth/login, "
                                        + "with the CUSTOMER role.")));
    }
}

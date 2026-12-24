package io.store.order.docs;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityScheme;

/**
 * Describes the Order API for OpenAPI / Swagger UI. The "bearerAuth" scheme lets you paste a CUSTOMER access
 * token into the "Authorize" button of Swagger UI and try the order endpoints.
 */
@Configuration
public class OpenApiConfig {

    public static final String BEARER = "bearerAuth";

    @Bean
    public OpenAPI orderOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("store.io Order API")
                        .version("v1")
                        .description("Checkout and the signed-in customer's orders. Checkout reads the cart from Cart, "
                                + "reserves stock in Catalog and stores a price snapshot; totals are computed here (LKR). "
                                + "Errors use RFC 7807 problem details (application/problem+json)."))
                .components(new Components()
                        .addSecuritySchemes(BEARER, new SecurityScheme()
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .bearerFormat("JWT")
                                .description("Access token (RS256, 15 minutes) from Auth's POST /api/v1/auth/login, "
                                        + "with the CUSTOMER role.")));
    }
}

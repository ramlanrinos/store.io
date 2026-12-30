package io.store.payment.docs;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityScheme;

/**
 * Describes the Payment API for OpenAPI / Swagger UI. This is a SIMULATED gateway (ADR-0009): no card data is ever
 * sent or stored. The "bearerAuth" scheme lets you paste a CUSTOMER access token into Swagger UI's "Authorize" button.
 */
@Configuration
public class OpenApiConfig {

    public static final String BEARER = "bearerAuth";
    public static final String INTERNAL_KEY = "internalKey";

    @Bean
    public OpenAPI paymentOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("store.io Payment API (demo gateway)")
                        .version("v1")
                        .description("A simulated payment gateway: the outcome depends on a demo scenario "
                                + "(SUCCESS, DECLINED, DELAYED), never on card data. Order creates payments through "
                                + "the internal API, and a customer can read their own payments. Amounts are LKR. "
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

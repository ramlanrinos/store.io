package io.store.auth.docs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import io.store.auth.TestJwtKeys;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The API description: public, complete, and in step with the real controllers. */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class OpenApiIntegrationTest {

    @Container
    @ServiceConnection
    static MySQLContainer mysql = new MySQLContainer("mysql:8.4");

    @DynamicPropertySource
    static void keys(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    RequestMappingHandlerMapping handlerMapping;

    private final JsonMapper json = JsonMapper.builder().build();

    private JsonNode apiDocs() throws Exception {
        String body = mvc.perform(get("/v3/api-docs")).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString();
        return json.readTree(body);
    }

    @Test
    void apiDocsArePublic() throws Exception {
        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.info.title").value("store.io Auth API"))
                .andExpect(jsonPath("$.components.securitySchemes.bearerAuth.scheme").value("bearer"));
    }

    @Test
    void swaggerUiIsPublic() throws Exception {
        // Swagger UI redirects /swagger-ui.html to its index page. A redirect (not a 401) proves it is reachable.
        mvc.perform(get("/swagger-ui.html")).andExpect(status().is3xxRedirection());
        mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isOk());
    }

    @Test
    void docsDoNotOpenUpTheApi() throws Exception {
        mvc.perform(get("/api/v1/auth/me")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/admin/ping")).andExpect(status().isUnauthorized());
    }

    @Test
    void docsOnlyAllowGet() throws Exception {
        mvc.perform(post("/v3/api-docs")).andExpect(status().isUnauthorized());
    }

    @Test
    void everyControllerEndpointIsDocumented() throws Exception {
        JsonNode paths = apiDocs().get("paths");
        Set<String> expected = new HashSet<>();
        for (RequestMappingInfo info : handlerMapping.getHandlerMethods().keySet()) {
            // Only our own API under /api/v1 (skips /health, springdoc's own endpoints and Spring's /error).
            for (String pattern : info.getPathPatternsCondition().getPatternValues()) {
                if (pattern.startsWith("/api/v1/")) {
                    info.getMethodsCondition().getMethods()
                            .forEach(m -> expected.add(m.name().toLowerCase() + " " + pattern));
                }
            }
        }
        Set<String> documented = new HashSet<>();
        paths.properties().forEach(e -> e.getValue().propertyNames()
                .forEach(method -> documented.add(method + " " + e.getKey())));

        assertThat(expected).isNotEmpty();
        assertThat(documented).containsAll(expected);
    }

    @Test
    void protectedEndpointsRequireBearerAndPublicOnesDoNot() throws Exception {
        JsonNode paths = apiDocs().get("paths");
        assertThat(paths.at("/~1api~1v1~1auth~1me/get/security/0/bearerAuth").isMissingNode()).isFalse();
        assertThat(paths.at("/~1api~1v1~1admin~1ping/get/security/0/bearerAuth").isMissingNode()).isFalse();
        assertThat(paths.at("/~1api~1v1~1auth~1login/post/security").isMissingNode()).isTrue();
    }

    @Test
    void errorResponsesAreProblemJson() throws Exception {
        JsonNode login401 = apiDocs().at("/paths/~1api~1v1~1auth~1login/post/responses/401/content");
        assertThat(login401.propertyNames()).contains("application/problem+json");
    }
}

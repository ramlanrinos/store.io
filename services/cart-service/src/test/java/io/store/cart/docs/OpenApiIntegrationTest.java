package io.store.cart.docs;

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

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import io.store.cart.TestJwtKeys;

/** The API description: public, complete, and in step with the real controllers. */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class OpenApiIntegrationTest {

    @Container
    @ServiceConnection
    static MySQLContainer mysql = new MySQLContainer("mysql:8.4");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
        registry.add("catalog.url", () -> "http://localhost:1");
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
                .andExpect(jsonPath("$.info.title").value("store.io Cart API"))
                .andExpect(jsonPath("$.components.securitySchemes.bearerAuth.scheme").value("bearer"))
                .andExpect(jsonPath("$.components.securitySchemes.internalKey.name").value("X-Internal-Key"));
    }

    @Test
    void swaggerUiIsPublic() throws Exception {
        mvc.perform(get("/swagger-ui.html")).andExpect(status().is3xxRedirection());
        mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isOk());
    }

    @Test
    void docsDoNotOpenUpTheCartApi() throws Exception {
        mvc.perform(get("/api/v1/cart")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/internal/carts/1")).andExpect(status().isUnauthorized());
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

        assertThat(expected).hasSize(7);
        assertThat(documented).containsAll(expected);
    }

    @Test
    void customerEndpointsNeedBearerAndInternalOnesNeedTheKey() throws Exception {
        JsonNode paths = apiDocs().get("paths");
        Set<String> bearer = new HashSet<>();
        Set<String> internalKey = new HashSet<>();
        Set<String> open = new HashSet<>();
        paths.properties().stream().filter(path -> path.getKey().startsWith("/api/v1/"))
                .forEach(path -> path.getValue().properties().forEach(op -> {
            String name = op.getKey() + " " + path.getKey();
            if (!op.getValue().at("/security/0/bearerAuth").isMissingNode()) {
                bearer.add(name);
            } else if (!op.getValue().at("/security/0/internalKey").isMissingNode()) {
                internalKey.add(name);
            } else {
                open.add(name);
            }
        }));

        assertThat(bearer).hasSize(5).allMatch(n -> n.contains("/api/v1/cart"));
        assertThat(internalKey).hasSize(2).allMatch(n -> n.contains("/api/v1/internal/"));
        assertThat(open).isEmpty();
    }
}

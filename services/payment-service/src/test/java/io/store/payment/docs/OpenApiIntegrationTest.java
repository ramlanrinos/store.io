package io.store.payment.docs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import io.store.payment.TestJwtKeys;

/** The API description: public, complete, and it never mentions card data. */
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
    }

    @Autowired
    MockMvc mvc;

    @Test
    void theDescriptionListsTheRealEndpointsAndSecuritySchemes() throws Exception {
        String body = mvc.perform(get("/v3/api-docs")).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString();
        JsonNode doc = JsonMapper.builder().build().readTree(body);

        assertThat(doc.at("/paths/~1api~1v1~1internal~1payments/post").isMissingNode()).isFalse();
        assertThat(doc.at("/paths/~1api~1v1~1internal~1payments~1{id}/get").isMissingNode()).isFalse();
        assertThat(doc.at("/paths/~1api~1v1~1payments~1{id}/get").isMissingNode()).isFalse();
        assertThat(doc.at("/components/securitySchemes/internalKey").isMissingNode()).isFalse();
        assertThat(doc.at("/components/securitySchemes/bearerAuth").isMissingNode()).isFalse();
        assertThat(body.toLowerCase()).doesNotContain("cardnumber").doesNotContain("cvv");
    }

    @Test
    void swaggerUiIsReachable() throws Exception {
        mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isOk());
    }
}

package io.store.payment.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import io.store.payment.TestJwtKeys;
import io.store.payment.TestTokens;

/** Who may call what in Payment (ADR-0009): the internal key opens the money API, a customer token only reads. */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class PaymentGuardIntegrationTest {

    private static final String BODY_TEMPLATE =
            "{\"orderId\":%d,\"customerId\":\"%s\",\"amount\":\"10.00\",\"scenario\":\"SUCCESS\"}";

    @Container
    @ServiceConnection
    static MySQLContainer mysql = new MySQLContainer("mysql:8.4");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void healthAndTheApiDescriptionArePublic() throws Exception {
        mockMvc.perform(get("/health")).andExpect(status().isOk());
        mockMvc.perform(get("/v3/api-docs")).andExpect(status().isOk());
    }

    // ---- the internal API: only the key ----

    @Test
    void theInternalPostWithoutOrWithAWrongKeyIs401() throws Exception {
        mockMvc.perform(internalPost(null, 9001, UUID.randomUUID()))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value("A valid internal key is required."));
        mockMvc.perform(internalPost("wrong-key-wrong-key-wrong", 9001, UUID.randomUUID()))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/internal/payments/1")).andExpect(status().isUnauthorized());
        Integer rows = jdbc.queryForObject("SELECT COUNT(*) FROM payments WHERE order_id = 9001", Integer.class);
        org.assertj.core.api.Assertions.assertThat(rows).isZero();
    }

    @Test
    void aCustomerOrAdminTokenDoesNotOpenTheInternalApi() throws Exception {
        UUID user = UUID.randomUUID();
        for (String role : new String[] { "CUSTOMER", "ADMIN" }) {
            mockMvc.perform(internalPost(null, 9002, user)
                    .header(HttpHeaders.AUTHORIZATION, TestTokens.bearer(role, user)))
                    .andExpect(status().isUnauthorized());
            mockMvc.perform(get("/api/v1/internal/payments/1")
                    .header(HttpHeaders.AUTHORIZATION, TestTokens.bearer(role, user)))
                    .andExpect(status().isUnauthorized());
        }
    }

    // ---- the customer read API: only a CUSTOMER token, only their own payment ----

    @Test
    void theInternalKeyDoesNotOpenTheCustomerApi() throws Exception {
        mockMvc.perform(get("/api/v1/payments/1").header("X-Internal-Key", TestJwtKeys.INTERNAL_KEY))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"));
    }

    @Test
    void aVisitorGets401AndAnAdminGets403OnTheCustomerApi() throws Exception {
        mockMvc.perform(get("/api/v1/payments/1")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/payments/1")
                .header(HttpHeaders.AUTHORIZATION, TestTokens.bearer("ADMIN", UUID.randomUUID())))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    }

    @Test
    void badOrExpiredTokensAre401() throws Exception {
        UUID user = UUID.randomUUID();
        mockMvc.perform(get("/api/v1/payments/1").header(HttpHeaders.AUTHORIZATION, "Bearer not.a.token"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/payments/1").header(HttpHeaders.AUTHORIZATION,
                TestTokens.bearer("CUSTOMER", user.toString(), "store.io-auth", Instant.now().minusSeconds(60))))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/payments/1").header(HttpHeaders.AUTHORIZATION,
                TestTokens.bearer("CUSTOMER", user.toString(), "someone-else", Instant.now().plusSeconds(60))))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/payments/1").header(HttpHeaders.AUTHORIZATION,
                TestTokens.bearer("CUSTOMER", "not-a-uuid", "store.io-auth", Instant.now().plusSeconds(60))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void aCustomerReadsOnlyTheirOwnPayment() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        String created = mockMvc.perform(internalPost(TestJwtKeys.INTERNAL_KEY, 9003, owner))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        long id = Long.parseLong(created.replaceAll(".*\"id\":(\\d+).*", "$1"));

        mockMvc.perform(get("/api/v1/payments/" + id)
                .header(HttpHeaders.AUTHORIZATION, TestTokens.bearer("CUSTOMER", owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"));
        // Someone else's payment looks exactly like a payment that does not exist.
        mockMvc.perform(get("/api/v1/payments/" + id)
                .header(HttpHeaders.AUTHORIZATION, TestTokens.bearer("CUSTOMER", other)))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/payments/99999999")
                .header(HttpHeaders.AUTHORIZATION, TestTokens.bearer("CUSTOMER", other)))
                .andExpect(status().isNotFound());
    }

    @Test
    void aCustomerCannotCreateAPaymentThroughTheCustomerApi() throws Exception {
        UUID user = UUID.randomUUID();
        mockMvc.perform(post("/api/v1/payments").contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, TestTokens.bearer("CUSTOMER", user))
                .header("Idempotency-Key", "k-" + UUID.randomUUID())
                .content(String.format(BODY_TEMPLATE, 9004, user)))
                .andExpect(status().is4xxClientError());
        Integer rows = jdbc.queryForObject("SELECT COUNT(*) FROM payments WHERE order_id = 9004", Integer.class);
        org.assertj.core.api.Assertions.assertThat(rows).isZero();
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder internalPost(
            String key, long orderId, UUID customer) {
        var builder = post("/api/v1/internal/payments").contentType(MediaType.APPLICATION_JSON)
                .header("Idempotency-Key", "k-" + UUID.randomUUID())
                .content(String.format(BODY_TEMPLATE, orderId, customer));
        return key == null ? builder : builder.header("X-Internal-Key", key);
    }
}

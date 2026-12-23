package io.store.cart.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import io.store.cart.TestJwtKeys;
import io.store.cart.TestTokens;

/** The cart API for the Order service (ADR-0008): only the shared key opens it, and it never shows prices. */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class InternalCartApiIntegrationTest {

    private static final String INTERNAL = "/api/v1/internal/carts/";
    private static final String KEY_HEADER = "X-Internal-Key";

    @Container
    @ServiceConnection
    static MySQLContainer mysql = new MySQLContainer("mysql:8.4");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
        registry.add("catalog.url", () -> "http://localhost:1"); // never called by the internal API
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void theKeyShowsTheItemsWithoutPrices() throws Exception {
        UUID customer = UUID.randomUUID();
        insert(customer, 7, 2);
        insert(customer, 3, 1);

        mockMvc.perform(get(INTERNAL + customer).header(KEY_HEADER, TestJwtKeys.INTERNAL_KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customerId").value(customer.toString()))
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].productId").value(7))
                .andExpect(jsonPath("$.items[0].quantity").value(2))
                .andExpect(jsonPath("$.items[0].price").doesNotExist())
                .andExpect(jsonPath("$.items[1].productId").value(3));
    }

    @Test
    void anEmptyOrUnknownCustomerGivesAnEmptyList() throws Exception {
        mockMvc.perform(get(INTERNAL + UUID.randomUUID()).header(KEY_HEADER, TestJwtKeys.INTERNAL_KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0));
    }

    @Test
    void clearingEmptiesOnlyThatCustomersCartAndIsSafeToRepeat() throws Exception {
        UUID customer = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        insert(customer, 1, 1);
        insert(other, 1, 1);

        mockMvc.perform(delete(INTERNAL + customer).header(KEY_HEADER, TestJwtKeys.INTERNAL_KEY))
                .andExpect(status().isNoContent());
        mockMvc.perform(delete(INTERNAL + customer).header(KEY_HEADER, TestJwtKeys.INTERNAL_KEY))
                .andExpect(status().isNoContent());

        assertThat(rows(customer)).isZero();
        assertThat(rows(other)).isEqualTo(1);
    }

    @Test
    void withoutTheKeyOrWithAWrongKeyTheAnswerIs401AndNothingChanges() throws Exception {
        UUID customer = UUID.randomUUID();
        insert(customer, 1, 1);

        mockMvc.perform(get(INTERNAL + customer)).andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
        mockMvc.perform(get(INTERNAL + customer).header(KEY_HEADER, "not-the-key-not-the-key"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(delete(INTERNAL + customer)).andExpect(status().isUnauthorized());
        mockMvc.perform(delete(INTERNAL + customer).header(KEY_HEADER, "")).andExpect(status().isUnauthorized());

        assertThat(rows(customer)).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ADMIN", "CUSTOMER"})
    void aUserTokenIsNotAKey(String role) throws Exception {
        UUID customer = UUID.randomUUID();
        insert(customer, 1, 1);

        mockMvc.perform(get(INTERNAL + customer).header(HttpHeaders.AUTHORIZATION, TestTokens.bearer(role, customer)))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(delete(INTERNAL + customer)
                .header(HttpHeaders.AUTHORIZATION, TestTokens.bearer(role, customer)))
                .andExpect(status().isUnauthorized());

        assertThat(rows(customer)).isEqualTo(1);
    }

    @Test
    void theUnauthorizedAnswerNeverEchoesTheKey() throws Exception {
        String attempt = "attempt-" + UUID.randomUUID();
        String answer = mockMvc.perform(get(INTERNAL + UUID.randomUUID()).header(KEY_HEADER, attempt))
                .andExpect(status().isUnauthorized())
                .andReturn().getResponse().getContentAsString();

        assertThat(answer).doesNotContain(attempt).doesNotContain(TestJwtKeys.INTERNAL_KEY);
    }

    @Test
    void aCustomerIdThatIsNotAUuidIsRejected() throws Exception {
        mockMvc.perform(get(INTERNAL + "42").header(KEY_HEADER, TestJwtKeys.INTERNAL_KEY))
                .andExpect(status().isBadRequest());
    }

    private void insert(UUID customerId, long productId, int quantity) {
        jdbc.update("INSERT INTO cart_items (customer_id, product_id, quantity) VALUES (?, ?, ?)",
                customerId.toString(), productId, quantity);
    }

    private int rows(UUID customerId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM cart_items WHERE customer_id = ?", Integer.class, customerId.toString());
    }
}

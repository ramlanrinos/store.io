package io.store.payment.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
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
import io.store.payment.payment.PaymentCompletionJob;
import tools.jackson.databind.json.JsonMapper;

/** Refunds for Order and the customer's transaction history (ADR-0009). */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class RefundApiIntegrationTest {

    private static final String PAYMENTS = "/api/v1/internal/payments";
    private static final AtomicLong ORDER_IDS = new AtomicLong(2000);

    @Container
    @ServiceConnection
    static MySQLContainer mysql = new MySQLContainer("mysql:8.4");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
        // A delayed payment announces itself to Order, which does not exist here: do not wait seconds for retries.
        registry.add("payment.webhook.retry-delays", () -> "10ms");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PaymentCompletionJob job;

    // ---- refund ----

    @Test
    void aSuccessfulPaymentIsRefundedInFull() throws Exception {
        UUID customer = UUID.randomUUID();
        long order = ORDER_IDS.incrementAndGet();
        long id = createPayment(order, customer, "250.50", "SUCCESS");

        refund(id).andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.status").value("REFUNDED"))
                .andExpect(jsonPath("$.amount").value(250.50));

        assertThat(jdbc.queryForObject("SELECT status FROM payments WHERE id = ?", String.class, id))
                .isEqualTo("REFUNDED");
        assertThat(jdbc.queryForObject(
                "SELECT CONCAT(amount, '/', outcome) FROM transactions WHERE payment_id = ? AND type = 'REFUND'",
                String.class, id)).isEqualTo("250.50/SUCCEEDED");
        // REFUNDED is not a live payment any more.
        assertThat(jdbc.queryForObject("SELECT active_order_id FROM payments WHERE id = ?", Long.class, id)).isNull();
    }

    @Test
    void refundingTwiceRefundsOnce() throws Exception {
        long id = createPayment(ORDER_IDS.incrementAndGet(), UUID.randomUUID(), "99.00", "SUCCESS");

        refund(id).andExpect(status().isOk());
        refund(id).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("REFUNDED"));
        refund(id).andExpect(status().isOk());

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM transactions WHERE payment_id = ? AND type = 'REFUND'", Integer.class, id))
                .isEqualTo(1);
    }

    @Test
    void aDelayedPaymentThatHasSucceededCanBeRefunded() throws Exception {
        long id = createPayment(ORDER_IDS.incrementAndGet(), UUID.randomUUID(), "40.00", "DELAYED");
        // Still pending: nothing was paid yet.
        refund(id).andExpect(status().isConflict());

        jdbc.update("UPDATE payments SET created_at = created_at - INTERVAL 1 HOUR WHERE id = ?", id);
        job.runOnce();

        refund(id).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("REFUNDED"));
    }

    @Test
    void aPendingPaymentCannotBeRefunded() throws Exception {
        long id = createPayment(ORDER_IDS.incrementAndGet(), UUID.randomUUID(), "40.00", "DELAYED");

        refund(id).andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.title").value("Payment cannot be refunded"));

        assertThat(jdbc.queryForObject("SELECT status FROM payments WHERE id = ?", String.class, id))
                .isEqualTo("PENDING");
        assertThat(refundRows(id)).isZero();
    }

    @Test
    void aFailedPaymentCannotBeRefunded() throws Exception {
        long id = createPayment(ORDER_IDS.incrementAndGet(), UUID.randomUUID(), "40.00", "DECLINED");

        refund(id).andExpect(status().isConflict());

        assertThat(jdbc.queryForObject("SELECT status FROM payments WHERE id = ?", String.class, id))
                .isEqualTo("FAILED");
        assertThat(refundRows(id)).isZero();
    }

    @Test
    void anUnknownPaymentIsNotFound() throws Exception {
        refund(987654321L).andExpect(status().isNotFound());
    }

    @Test
    void aRefundNeedsTheInternalKey() throws Exception {
        long id = createPayment(ORDER_IDS.incrementAndGet(), UUID.randomUUID(), "10.00", "SUCCESS");

        mockMvc.perform(post(PAYMENTS + "/" + id + "/refund")).andExpect(status().isUnauthorized());
        mockMvc.perform(post(PAYMENTS + "/" + id + "/refund").header("X-Internal-Key", "a-wrong-key-0123456789"))
                .andExpect(status().isUnauthorized());
        // A customer's token is not an internal key either.
        mockMvc.perform(post(PAYMENTS + "/" + id + "/refund")
                .header("Authorization", TestTokens.bearer("CUSTOMER", UUID.randomUUID())))
                .andExpect(status().isUnauthorized());

        assertThat(jdbc.queryForObject("SELECT status FROM payments WHERE id = ?", String.class, id))
                .isEqualTo("SUCCEEDED");
    }

    // ---- transaction history ----

    @Test
    void theHistoryShowsTheChargeAndThenTheRefund() throws Exception {
        UUID customer = UUID.randomUUID();
        long id = createPayment(ORDER_IDS.incrementAndGet(), customer, "75.25", "SUCCESS");

        history(id, customer).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].type").value("CHARGE"))
                .andExpect(jsonPath("$[0].amount").value(75.25))
                .andExpect(jsonPath("$[0].outcome").value("SUCCEEDED"))
                .andExpect(jsonPath("$[0].createdAt").isNotEmpty());

        refund(id).andExpect(status().isOk());

        history(id, customer).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].type").value("CHARGE"))
                .andExpect(jsonPath("$[1].type").value("REFUND"))
                .andExpect(jsonPath("$[1].amount").value(75.25))
                .andExpect(jsonPath("$[1].outcome").value("SUCCEEDED"));
    }

    @Test
    void aFailedChargeIsInTheHistoryToo() throws Exception {
        UUID customer = UUID.randomUUID();
        long id = createPayment(ORDER_IDS.incrementAndGet(), customer, "12.00", "DECLINED");

        history(id, customer).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].type").value("CHARGE"))
                .andExpect(jsonPath("$[0].outcome").value("FAILED"));
    }

    @Test
    void aCustomerSeesOnlyTheirOwnHistory() throws Exception {
        UUID owner = UUID.randomUUID();
        long id = createPayment(ORDER_IDS.incrementAndGet(), owner, "30.00", "SUCCESS");

        // Someone else's payment looks exactly like a payment that does not exist.
        history(id, UUID.randomUUID()).andExpect(status().isNotFound());
        history(987654321L, owner).andExpect(status().isNotFound());
    }

    @Test
    void theHistoryNeedsACustomerToken() throws Exception {
        UUID customer = UUID.randomUUID();
        long id = createPayment(ORDER_IDS.incrementAndGet(), customer, "30.00", "SUCCESS");

        mockMvc.perform(get("/api/v1/payments/" + id + "/transactions")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/payments/" + id + "/transactions")
                .header("Authorization", TestTokens.bearer("ADMIN", customer))).andExpect(status().isForbidden());
        // The internal key opens the internal API only, not the customer API.
        mockMvc.perform(get("/api/v1/payments/" + id + "/transactions")
                .header("X-Internal-Key", TestJwtKeys.INTERNAL_KEY)).andExpect(status().isUnauthorized());
    }

    // ---- helpers ----

    private long createPayment(long orderId, UUID customer, String amount, String scenario) throws Exception {
        String body = "{\"orderId\":%d,\"customerId\":\"%s\",\"amount\":\"%s\",\"scenario\":\"%s\"}"
                .formatted(orderId, customer, amount, scenario);
        String response = mockMvc.perform(post(PAYMENTS).header("X-Internal-Key", TestJwtKeys.INTERNAL_KEY)
                .header("Idempotency-Key", UUID.randomUUID().toString()).contentType(MediaType.APPLICATION_JSON)
                .content(body)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return JsonMapper.builder().build().readTree(response).get("id").asLong();
    }

    private org.springframework.test.web.servlet.ResultActions refund(long id) throws Exception {
        return mockMvc.perform(post(PAYMENTS + "/" + id + "/refund").header("X-Internal-Key", TestJwtKeys.INTERNAL_KEY));
    }

    private org.springframework.test.web.servlet.ResultActions history(long id, UUID customer) throws Exception {
        return mockMvc.perform(get("/api/v1/payments/" + id + "/transactions")
                .header("Authorization", TestTokens.bearer("CUSTOMER", customer)));
    }

    private int refundRows(long paymentId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM transactions WHERE payment_id = ? AND type = 'REFUND'",
                Integer.class, paymentId);
    }
}

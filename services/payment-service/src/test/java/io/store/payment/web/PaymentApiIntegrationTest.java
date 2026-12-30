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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import io.store.payment.TestJwtKeys;

/** The internal payment API for Order (ADR-0009): scenarios, idempotency, the one-live-payment rule, validation. */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class PaymentApiIntegrationTest {

    private static final String URL = "/api/v1/internal/payments";
    private static final String KEY_HEADER = "X-Internal-Key";
    private static final AtomicLong ORDER_IDS = new AtomicLong(1000);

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
    void successSucceedsAtOnce() throws Exception {
        long order = ORDER_IDS.incrementAndGet();
        pay(newKey(), order, UUID.randomUUID(), "250.00", "SUCCESS")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.orderId").value(order))
                .andExpect(jsonPath("$.amount").value(250.00))
                .andExpect(jsonPath("$.currency").value("LKR"))
                .andExpect(jsonPath("$.scenario").value("SUCCESS"));
    }

    @Test
    void declinedFailsAtOnce() throws Exception {
        pay(newKey(), ORDER_IDS.incrementAndGet(), UUID.randomUUID(), "99.50", "DECLINED")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("FAILED"));
    }

    @Test
    void delayedStaysPending() throws Exception {
        pay(newKey(), ORDER_IDS.incrementAndGet(), UUID.randomUUID(), "10.00", "DELAYED")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"));
    }

    @Test
    void everyPaymentGetsAChargeRecord() throws Exception {
        long order = ORDER_IDS.incrementAndGet();
        pay(newKey(), order, UUID.randomUUID(), "75.00", "DECLINED").andExpect(status().isCreated());
        var rows = jdbc.queryForList("""
                SELECT t.type, t.outcome, t.amount FROM transactions t JOIN payments p ON p.id = t.payment_id
                WHERE p.order_id = ?""", order);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0)).containsEntry("type", "CHARGE").containsEntry("outcome", "FAILED");
    }

    @Test
    void theSameRequestTwiceReturnsTheFirstPaymentAndChargesOnce() throws Exception {
        String key = newKey();
        long order = ORDER_IDS.incrementAndGet();
        UUID customer = UUID.randomUUID();
        String first = pay(key, order, customer, "300.00", "SUCCESS").andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String second = pay(key, order, customer, "300.00", "SUCCESS").andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(second).isEqualTo(first);
        assertThat(count(order)).isEqualTo(1);
    }

    @Test
    void theAmountWrittenWithOrWithoutDecimalsIsTheSameRequest() throws Exception {
        String key = newKey();
        long order = ORDER_IDS.incrementAndGet();
        UUID customer = UUID.randomUUID();
        pay(key, order, customer, "300", "SUCCESS").andExpect(status().isCreated());
        pay(key, order, customer, "300.00", "SUCCESS").andExpect(status().isOk());
    }

    @Test
    void theSameKeyWithADifferentRequestIsRefused() throws Exception {
        String key = newKey();
        long order = ORDER_IDS.incrementAndGet();
        UUID customer = UUID.randomUUID();
        pay(key, order, customer, "300.00", "SUCCESS").andExpect(status().isCreated());
        pay(key, order, customer, "301.00", "SUCCESS").andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.title").value("Idempotency key reused"));
        pay(key, order, customer, "300.00", "DECLINED").andExpect(status().isUnprocessableEntity());
        pay(key, ORDER_IDS.incrementAndGet(), customer, "300.00", "SUCCESS").andExpect(status().isUnprocessableEntity());
        assertThat(count(order)).isEqualTo(1);
    }

    @Test
    void aSecondLivePaymentForTheSameOrderIsRefusedEvenWithAnotherKey() throws Exception {
        long order = ORDER_IDS.incrementAndGet();
        UUID customer = UUID.randomUUID();
        pay(newKey(), order, customer, "50.00", "SUCCESS").andExpect(status().isCreated());
        pay(newKey(), order, customer, "50.00", "SUCCESS").andExpect(status().isConflict())
                .andExpect(jsonPath("$.title").value("Order already has a payment"));
        assertThat(count(order)).isEqualTo(1);
    }

    @Test
    void aPendingPaymentAlsoBlocksANewOne() throws Exception {
        long order = ORDER_IDS.incrementAndGet();
        UUID customer = UUID.randomUUID();
        pay(newKey(), order, customer, "50.00", "DELAYED").andExpect(status().isCreated());
        pay(newKey(), order, customer, "50.00", "SUCCESS").andExpect(status().isConflict());
    }

    @Test
    void afterADeclineTheCustomerCanTryAgainWithANewKey() throws Exception {
        long order = ORDER_IDS.incrementAndGet();
        UUID customer = UUID.randomUUID();
        pay(newKey(), order, customer, "50.00", "DECLINED").andExpect(status().isCreated());
        pay(newKey(), order, customer, "50.00", "DECLINED").andExpect(status().isCreated());
        pay(newKey(), order, customer, "50.00", "SUCCESS").andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("SUCCEEDED"));
        assertThat(count(order)).isEqualTo(3);
    }

    @Test
    void aSuccessfulOrderCannotBePaidAgainAfterwards() throws Exception {
        long order = ORDER_IDS.incrementAndGet();
        UUID customer = UUID.randomUUID();
        pay(newKey(), order, customer, "50.00", "SUCCESS").andExpect(status().isCreated());
        pay(newKey(), order, customer, "50.00", "DECLINED").andExpect(status().isConflict());
    }

    @Test
    void theInternalReadShowsAPayment() throws Exception {
        long order = ORDER_IDS.incrementAndGet();
        String body = pay(newKey(), order, UUID.randomUUID(), "12.00", "SUCCESS").andReturn().getResponse()
                .getContentAsString();
        long id = Long.parseLong(body.replaceAll(".*\"id\":(\\d+).*", "$1"));
        mockMvc.perform(get(URL + "/" + id).header(KEY_HEADER, TestJwtKeys.INTERNAL_KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"));
        mockMvc.perform(get(URL + "/999999999").header(KEY_HEADER, TestJwtKeys.INTERNAL_KEY))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    }

    // ---- validation ----

    @Test
    void theIdempotencyKeyIsRequired() throws Exception {
        mockMvc.perform(post(URL).header(KEY_HEADER, TestJwtKeys.INTERNAL_KEY).contentType(MediaType.APPLICATION_JSON)
                .content(body(5, UUID.randomUUID(), "10.00", "SUCCESS")))
                .andExpect(status().isBadRequest());
    }

    @ParameterizedTest
    @ValueSource(strings = {"has space", "semi;colon", "slash/", "ünïcode"})
    void aBadIdempotencyKeyIsRefused(String key) throws Exception {
        pay(key, 5, UUID.randomUUID(), "10.00", "SUCCESS").andExpect(status().isBadRequest());
    }

    @Test
    void aTooLongIdempotencyKeyIsRefused() throws Exception {
        pay("k".repeat(65), 5, UUID.randomUUID(), "10.00", "SUCCESS").andExpect(status().isBadRequest());
        pay("k".repeat(64), ORDER_IDS.incrementAndGet(), UUID.randomUUID(), "10.00", "SUCCESS")
                .andExpect(status().isCreated());
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "0.00", "-5.00", "10.005", "12345678901.00", "abc"})
    void aBadAmountIsRefused(String amount) throws Exception {
        mockMvc.perform(post(URL).header(KEY_HEADER, TestJwtKeys.INTERNAL_KEY).header("Idempotency-Key", newKey())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"orderId\":5,\"customerId\":\"" + UUID.randomUUID() + "\",\"amount\":\"" + amount
                        + "\",\"scenario\":\"SUCCESS\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    }

    @ParameterizedTest
    @ValueSource(strings = {"CARD", "success", "", "null"})
    void anUnknownScenarioIsRefused(String scenario) throws Exception {
        mockMvc.perform(post(URL).header(KEY_HEADER, TestJwtKeys.INTERNAL_KEY).header("Idempotency-Key", newKey())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"orderId\":5,\"customerId\":\"" + UUID.randomUUID() + "\",\"amount\":\"10.00\","
                        + "\"scenario\":" + ("null".equals(scenario) ? "null" : "\"" + scenario + "\"") + "}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void badIdsAndMissingFieldsAreRefused() throws Exception {
        mockMvc.perform(post(URL).header(KEY_HEADER, TestJwtKeys.INTERNAL_KEY).header("Idempotency-Key", newKey())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"orderId\":0,\"customerId\":\"not-a-uuid\",\"amount\":\"10.00\",\"scenario\":\"SUCCESS\"}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post(URL).header(KEY_HEADER, TestJwtKeys.INTERNAL_KEY).header("Idempotency-Key", newKey())
                .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.length()").value(4));
        mockMvc.perform(post(URL).header(KEY_HEADER, TestJwtKeys.INTERNAL_KEY).header("Idempotency-Key", newKey())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"orderId\":1.5,\"customerId\":\"" + UUID.randomUUID()
                        + "\",\"amount\":\"10.00\",\"scenario\":\"SUCCESS\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void aCardNumberInTheBodyIsNotAcceptedOrStored() throws Exception {
        // Unknown fields are ignored by Jackson, but nothing in the model could ever keep them.
        // Fixed ids, so the "4242" search below cannot match by accident (a random UUID might contain it).
        long order = ORDER_IDS.incrementAndGet();
        String customer = "00000000-0000-4000-8000-000000000001";
        mockMvc.perform(post(URL).header(KEY_HEADER, TestJwtKeys.INTERNAL_KEY).header("Idempotency-Key", "card-test-" + order)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"orderId\":" + order + ",\"customerId\":\"" + customer
                        + "\",\"amount\":\"10.00\",\"scenario\":\"SUCCESS\",\"cardNumber\":\"4242424242424242\"}"))
                .andExpect(status().isCreated())
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("4242"))));
        Integer stored = jdbc.queryForObject("""
                SELECT COUNT(*) FROM payments WHERE order_id = ? AND CONCAT_WS('|', order_id, customer_id, amount,
                scenario, status, idempotency_key, request_hash) LIKE '%4242%'""", Integer.class, order);
        assertThat(stored).isZero();
    }

    // ---- helpers ----

    private ResultActions pay(String key, long orderId, UUID customer, String amount, String scenario)
            throws Exception {
        return mockMvc.perform(post(URL).header(KEY_HEADER, TestJwtKeys.INTERNAL_KEY).header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON).content(body(orderId, customer, amount, scenario)));
    }

    private static String body(long orderId, UUID customer, String amount, String scenario) {
        return "{\"orderId\":" + orderId + ",\"customerId\":\"" + customer + "\",\"amount\":\"" + amount
                + "\",\"scenario\":\"" + scenario + "\"}";
    }

    private static String newKey() {
        return "key-" + UUID.randomUUID();
    }

    private int count(long orderId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM payments WHERE order_id = ?", Integer.class, orderId);
    }
}

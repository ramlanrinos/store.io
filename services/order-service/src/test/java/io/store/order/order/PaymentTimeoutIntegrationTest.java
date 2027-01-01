package io.store.order.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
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
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import com.jayway.jsonpath.JsonPath;

import io.store.order.StubCart;
import io.store.order.StubCatalog;
import io.store.order.StubPayment;
import io.store.order.TestJwtKeys;
import io.store.order.TestTokens;
import io.store.order.TestWebhook;

/**
 * The payment timeout job (ADR-0009) against a real MySQL 8.4 and fake Cart, Catalog and Payment servers.
 * Orders are made old by moving their created_at 20 minutes back; the timeout is the default 15 minutes.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class PaymentTimeoutIntegrationTest {

    private static final String ORDERS = "/api/v1/orders";
    private static final String ADDRESS = """
            {"shipping":{"name":"Nimal Perera","line1":"12 Galle Road","city":"Colombo","phone":"0771234567"}}""";
    private static final StubCart CART = new StubCart();
    private static final StubCatalog CATALOG = new StubCatalog();
    private static final StubPayment PAYMENT = new StubPayment();

    @Container
    @ServiceConnection
    static MySQLContainer mysql = new MySQLContainer("mysql:8.4");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
        registry.add("cart.url", CART::url);
        registry.add("catalog.url", CATALOG::url);
        registry.add("payment.url", PAYMENT::url);
        registry.add("catalog.read-timeout", () -> "700ms");
        registry.add("payment.read-timeout", () -> "700ms");
    }

    @AfterAll
    static void stopFakes() {
        CART.stop();
        CATALOG.stop();
        PAYMENT.stop();
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PaymentTimeoutJob job;

    private UUID customer;
    private String token;

    @BeforeEach
    void freshCustomerAndFakes() {
        // Orders of earlier tests are made young again, so this test's job runs see only their own orders.
        jdbc.update("UPDATE orders SET created_at = CURRENT_TIMESTAMP(6) WHERE status = 'PENDING_PAYMENT'");
        CART.reset();
        CATALOG.reset();
        PAYMENT.reset();
        CATALOG.product(1, "Wireless Mouse", "150.50", 20);
        customer = UUID.randomUUID();
        token = TestTokens.bearer("CUSTOMER", customer);
    }

    @Test
    void anOldUnpaidOrderFailsAndItsStockIsAvailableAgain() throws Exception {
        long id = checkoutOneMouse();
        assertThat(CATALOG.stockOf(1)).isEqualTo(19);
        makeOld(id);

        assertThat(job.runOnce()).isEqualTo(1);

        assertThat(statusOf(id)).isEqualTo("FAILED");
        assertThat(CATALOG.stockOf(1)).isEqualTo(20);
        assertThat(CATALOG.hasReservation(id)).isFalse();
    }

    @Test
    void runningTheJobTwiceIsSafe() throws Exception {
        long id = checkoutOneMouse();
        makeOld(id);
        job.runOnce();
        CATALOG.resetCounter();

        assertThat(job.runOnce()).isZero();

        assertThat(statusOf(id)).isEqualTo("FAILED");
        assertThat(CATALOG.stockOf(1)).isEqualTo(20);
        assertThat(CATALOG.requests()).isZero(); // no second release
    }

    @Test
    void youngOrdersAndOrdersInOtherStatesAreLeftAlone() throws Exception {
        long young = checkoutOneMouse();
        long paid = insertOld("PAID");
        long cancelled = insertOld("CANCELLED");
        long failed = insertOld("FAILED");
        long refunded = insertOld("REFUNDED");
        long pending = insertOld("PENDING");
        CATALOG.resetCounter(); // the checkout above already called Catalog

        assertThat(job.runOnce()).isZero();

        assertThat(statusOf(young)).isEqualTo("PENDING_PAYMENT");
        assertThat(statusOf(paid)).isEqualTo("PAID");
        assertThat(statusOf(cancelled)).isEqualTo("CANCELLED");
        assertThat(statusOf(failed)).isEqualTo("FAILED");
        assertThat(statusOf(refunded)).isEqualTo("REFUNDED");
        assertThat(statusOf(pending)).isEqualTo("PENDING"); // a running checkout is not this job's business
        assertThat(CATALOG.requests()).isZero();
    }

    @Test
    void aPendingAttemptThatPaymentSaysSucceededMakesTheOrderPaidNotFailed() throws Exception {
        long id = checkoutOneMouse();
        pay(id, "DELAYED");
        long paymentId = PAYMENT.byKey("order-" + id + "-attempt-1").id();
        PAYMENT.complete(paymentId); // succeeded, but the webhook has not arrived
        makeOld(id);

        assertThat(job.runOnce()).isZero();

        assertThat(statusOf(id)).isEqualTo("PAID");
        assertThat(CATALOG.stockOf(1)).isEqualTo(19); // a paid order keeps its stock
        assertThat(PAYMENT.refundCalls()).isZero();
    }

    @Test
    void aStillPendingAttemptDoesNotSaveTheOrderAndALateSuccessIsRefunded() throws Exception {
        long id = checkoutOneMouse();
        pay(id, "DELAYED");
        long paymentId = PAYMENT.byKey("order-" + id + "-attempt-1").id();
        makeOld(id);

        assertThat(job.runOnce()).isEqualTo(1);
        assertThat(statusOf(id)).isEqualTo("FAILED");
        assertThat(CATALOG.stockOf(1)).isEqualTo(20);

        // Payment finishes later and sends its webhook: Order refunds it, because the order is gone.
        PAYMENT.complete(paymentId);
        String body = TestWebhook.succeededBody(paymentId, id);
        String timestamp = TestWebhook.now();
        mockMvc.perform(post("/api/v1/internal/payment-events").contentType(MediaType.APPLICATION_JSON)
                .header("X-Webhook-Timestamp", timestamp)
                .header("X-Webhook-Signature", TestWebhook.signature(TestWebhook.SECRET, timestamp, body))
                .content(body)).andExpect(status().isOk());

        assertThat(statusOf(id)).isEqualTo("FAILED");
        assertThat(PAYMENT.byKey("order-" + id + "-attempt-1").status()).isEqualTo("REFUNDED");
    }

    @Test
    void ifPaymentCannotBeReachedTheOrderWaitsForTheNextRun() throws Exception {
        long id = checkoutOneMouse();
        pay(id, "DELAYED");
        makeOld(id);
        PAYMENT.failWith(500);

        assertThat(job.runOnce()).isZero();
        assertThat(statusOf(id)).isEqualTo("PENDING_PAYMENT");
        assertThat(CATALOG.stockOf(1)).isEqualTo(19);

        PAYMENT.failWith(0);
        assertThat(job.runOnce()).isEqualTo(1);
        assertThat(statusOf(id)).isEqualTo("FAILED");
        assertThat(CATALOG.stockOf(1)).isEqualTo(20);
    }

    @Test
    void oneOrderThatCannotBeHandledDoesNotStopTheOthers() throws Exception {
        long stuck = checkoutOneMouse();
        pay(stuck, "DELAYED");
        makeOld(stuck);
        // A second customer whose order has no pending attempt: it does not need Payment.
        UUID other = UUID.randomUUID();
        CART.put(other, 1, 1);
        long plain = idOf(mockMvc.perform(post(ORDERS).header(HttpHeaders.AUTHORIZATION, TestTokens.bearer("CUSTOMER", other))
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON).content(ADDRESS)).andExpect(status().isCreated()));
        makeOld(plain);
        PAYMENT.failWith(500);

        assertThat(job.runOnce()).isEqualTo(1);

        assertThat(statusOf(stuck)).isEqualTo("PENDING_PAYMENT");
        assertThat(statusOf(plain)).isEqualTo("FAILED");
    }

    @Test
    void ifCatalogIsDownTheOrderStillFailsAndTheStockWaitsForCleanUp() throws Exception {
        long id = checkoutOneMouse();
        makeOld(id);
        CATALOG.failWith(500);

        assertThat(job.runOnce()).isEqualTo(1);
        CATALOG.failWith(0);

        assertThat(statusOf(id)).isEqualTo("FAILED");
        assertThat(CATALOG.stockOf(1)).isEqualTo(19); // still reserved: logged, cleaned up in M7 (see #97)
    }

    @Test
    void aPaymentAndTheJobAtTheSameMomentEndInAConsistentState() throws Exception {
        for (int round = 0; round < 8; round++) {
            CATALOG.reset();
            PAYMENT.reset();
            CATALOG.product(1, "Wireless Mouse", "150.50", 20);
            long id = checkoutOneMouse();
            makeOld(id);

            ExecutorService pool = Executors.newFixedThreadPool(2);
            try {
                CountDownLatch go = new CountDownLatch(1);
                Future<?> paying = pool.submit(() -> {
                    go.await();
                    return pay(id, "SUCCESS");
                });
                Future<?> timing = pool.submit(() -> {
                    go.await();
                    return job.runOnce();
                });
                go.countDown();
                paying.get(30, TimeUnit.SECONDS);
                timing.get(30, TimeUnit.SECONDS);
            } finally {
                pool.shutdownNow();
            }

            String status = statusOf(id);
            if (status.equals("PAID")) {
                assertThat(CATALOG.stockOf(1)).as("round %d paid", round).isEqualTo(19);
                assertThat(PAYMENT.refundCalls()).as("round %d paid", round).isZero();
            } else {
                assertThat(status).as("round %d", round).isEqualTo("FAILED");
                assertThat(CATALOG.stockOf(1)).as("round %d failed", round).isEqualTo(20);
                // If a payment went through, it was refunded: nobody is charged for a failed order.
                PAYMENT.all().forEach(p -> assertThat(p.status()).isIn("REFUNDED", "FAILED"));
            }
        }
    }

    // ---- helpers ----

    private long checkoutOneMouse() throws Exception {
        CART.put(customer, 1, 1);
        return idOf(mockMvc.perform(post(ORDERS).header(HttpHeaders.AUTHORIZATION, token)
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON).content(ADDRESS)).andExpect(status().isCreated()));
    }

    private ResultActions pay(long id, String scenario) throws Exception {
        return mockMvc.perform(post(ORDERS + "/" + id + "/pay").header(HttpHeaders.AUTHORIZATION, token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"scenario\":\"" + scenario + "\"}"));
    }

    private void makeOld(long id) {
        jdbc.update("UPDATE orders SET created_at = created_at - INTERVAL 20 MINUTE WHERE id = ?", id);
    }

    private long insertOld(String status) {
        jdbc.update("INSERT INTO orders (customer_id, status, total, shipping_name, shipping_line1, shipping_city, "
                + "shipping_phone) VALUES (?, ?, 10.00, 'A', 'B', 'C', '0771234567')", UUID.randomUUID().toString(),
                status);
        long id = jdbc.queryForObject("SELECT MAX(id) FROM orders", Long.class);
        makeOld(id);
        return id;
    }

    private String statusOf(long id) {
        return jdbc.queryForObject("SELECT status FROM orders WHERE id = ?", String.class, id);
    }

    private static long idOf(ResultActions result) throws Exception {
        Number id = JsonPath.read(result.andReturn().getResponse().getContentAsString(), "$.id");
        return id.longValue();
    }
}

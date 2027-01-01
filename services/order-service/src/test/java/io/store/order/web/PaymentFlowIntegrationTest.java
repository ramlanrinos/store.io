package io.store.order.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
import io.store.order.client.PaymentClient;
import io.store.order.client.PaymentResult;
import io.store.order.order.OrderRepository;
import io.store.order.order.PaymentScenario;

/**
 * Pay, webhook, cancel and refund (ADR-0009) against a real MySQL 8.4 and fake Cart, Catalog and Payment servers
 * that keep the real contracts. Every test uses its own customer.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class PaymentFlowIntegrationTest {

    private static final String ORDERS = "/api/v1/orders";
    private static final String EVENTS = "/api/v1/internal/payment-events";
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
        registry.add("cart.read-timeout", () -> "700ms");
        registry.add("catalog.read-timeout", () -> "700ms");
        registry.add("payment.read-timeout", () -> "700ms");
        registry.add("cart.connect-timeout", () -> "500ms");
        registry.add("catalog.connect-timeout", () -> "500ms");
        registry.add("payment.connect-timeout", () -> "500ms");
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
    private PaymentClient paymentClient;

    @Autowired
    private OrderRepository orderRepository;

    private UUID customer;
    private String token;

    @BeforeEach
    void freshCustomerAndFakes() {
        CART.reset();
        CATALOG.reset();
        PAYMENT.reset();
        CATALOG.product(1, "Wireless Mouse", "150.50", 20).product(2, "USB Cable", "99.99", 5);
        customer = UUID.randomUUID();
        token = TestTokens.bearer("CUSTOMER", customer);
    }

    // ---- who may call what ----

    @Test
    void payNeedsACustomerToken() throws Exception {
        mockMvc.perform(post(ORDERS + "/1/pay").contentType(MediaType.APPLICATION_JSON).content(scenario("SUCCESS")))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post(ORDERS + "/1/pay").header(HttpHeaders.AUTHORIZATION, TestTokens.bearer("ADMIN", UUID.randomUUID()))
                .contentType(MediaType.APPLICATION_JSON).content(scenario("SUCCESS")))
                .andExpect(status().isForbidden());
    }

    @Test
    void aCustomerCannotPaySomeoneElsesOrder() throws Exception {
        long id = checkoutOneMouse();

        pay(id, "SUCCESS", TestTokens.bearer("CUSTOMER", UUID.randomUUID())).andExpect(status().isNotFound());

        assertThat(statusOf(id)).isEqualTo("PENDING_PAYMENT");
        assertThat(PAYMENT.all()).isEmpty();
    }

    @Test
    void theScenarioIsRequiredAndMustBeKnown() throws Exception {
        long id = checkoutOneMouse();
        for (String body : new String[] {"{}", "{\"scenario\":\"VISA\"}", "{\"scenario\":null}", ""}) {
            mockMvc.perform(post(ORDERS + "/" + id + "/pay").header(HttpHeaders.AUTHORIZATION, token)
                    .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }
        assertThat(PAYMENT.all()).isEmpty();
    }

    // ---- pay ----

    @Test
    void checkoutThenPayWithSuccessMakesTheOrderPaid() throws Exception {
        long id = checkoutOneMouse();

        ResultActions paid = pay(id, "SUCCESS", token).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PAID"))
                .andExpect(jsonPath("$.paymentPending").value(false))
                .andExpect(jsonPath("$.failedAttempts").value(0));

        assertThat(PAYMENT.all()).hasSize(1);
        StubPayment.Payment payment = PAYMENT.byKey("order-" + id + "-attempt-1");
        assertThat(payment).isNotNull();
        assertThat(payment.orderId()).isEqualTo(id);
        assertThat(payment.status()).isEqualTo("SUCCEEDED");
        assertThat(jdbc.queryForObject("SELECT payment_id FROM orders WHERE id = ?", Long.class, id))
                .isEqualTo(payment.id());
        // The order shows its payment id, so the page can load the transactions.
        paid.andExpect(jsonPath("$.paymentId").value((int) payment.id()));
        show(id).andExpect(jsonPath("$.paymentId").value((int) payment.id()));
        assertThat(CATALOG.stockOf(1)).isEqualTo(19); // paid orders keep their stock
    }

    @Test
    void theAmountIsTheOrdersOwnTotalWhateverTheBodySays() throws Exception {
        CART.put(customer, 1, 2).put(customer, 2, 1);
        long id = idOf(checkout().andExpect(status().isCreated())); // 2 x 150.50 + 99.99 = 400.99

        mockMvc.perform(post(ORDERS + "/" + id + "/pay").header(HttpHeaders.AUTHORIZATION, token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"scenario\":\"SUCCESS\",\"amount\":1.00}"))
                .andExpect(status().isOk());

        assertThat(PAYMENT.all().get(0).amount()).isEqualByComparingTo(new BigDecimal("400.99"));
    }

    @Test
    void aDeclinedAttemptLeavesTheOrderOpenAndTheNextAttemptGetsANewKey() throws Exception {
        long id = checkoutOneMouse();

        pay(id, "DECLINED", token).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING_PAYMENT"))
                .andExpect(jsonPath("$.failedAttempts").value(1))
                .andExpect(jsonPath("$.paymentId").value(org.hamcrest.Matchers.nullValue())); // a decline stores no payment
        pay(id, "SUCCESS", token).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PAID"))
                .andExpect(jsonPath("$.failedAttempts").value(1));

        assertThat(PAYMENT.keysSeen()).containsExactly("order-" + id + "-attempt-1", "order-" + id + "-attempt-2");
    }

    @Test
    void afterThreeDeclinesTheOrderFailsAndTheStockGoesBack() throws Exception {
        long id = checkoutOneMouse();
        assertThat(CATALOG.stockOf(1)).isEqualTo(19);

        pay(id, "DECLINED", token).andExpect(jsonPath("$.status").value("PENDING_PAYMENT"));
        pay(id, "DECLINED", token).andExpect(jsonPath("$.status").value("PENDING_PAYMENT"));
        assertThat(CATALOG.stockOf(1)).isEqualTo(19);
        pay(id, "DECLINED", token).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.failedAttempts").value(3));

        assertThat(CATALOG.stockOf(1)).isEqualTo(20);
        assertThat(CATALOG.hasReservation(id)).isFalse();
        pay(id, "SUCCESS", token).andExpect(status().isConflict());
        cancel(id, token).andExpect(status().isConflict());
    }

    @Test
    void aDelayedAttemptStaysPendingAndBlocksAnotherPayAndACancel() throws Exception {
        long id = checkoutOneMouse();

        pay(id, "DELAYED", token).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING_PAYMENT"))
                .andExpect(jsonPath("$.paymentPending").value(true))
                .andExpect(jsonPath("$.paymentId").isNotEmpty());

        pay(id, "SUCCESS", token).andExpect(status().isConflict())
                .andExpect(jsonPath("$.title").value("Order cannot be paid"));
        cancel(id, token).andExpect(status().isConflict())
                .andExpect(jsonPath("$.title").value("Order cannot be cancelled"));
        assertThat(PAYMENT.all()).hasSize(1);
        assertThat(CATALOG.stockOf(1)).isEqualTo(19);
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "PAID", "FAILED", "CANCELLED", "REFUNDED"})
    void anOrderThatIsNotWaitingForPaymentCannotBePaid(String state) throws Exception {
        long id = insertOrder(customer, state);

        pay(id, "SUCCESS", token).andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.title").value("Order cannot be paid"));

        assertThat(statusOf(id)).isEqualTo(state);
        assertThat(PAYMENT.all()).isEmpty();
    }

    @Test
    void ifPaymentIsDownThePayIs503AndTheOrderIsUnchanged() throws Exception {
        long id = checkoutOneMouse();
        PAYMENT.failWith(500);

        pay(id, "SUCCESS", token).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.title").value("Payment unavailable"));
        PAYMENT.failWith(0);

        assertThat(statusOf(id)).isEqualTo("PENDING_PAYMENT");
        assertThat(jdbc.queryForObject("SELECT failed_attempts FROM orders WHERE id = ?", Integer.class, id)).isZero();
        pay(id, "SUCCESS", token).andExpect(jsonPath("$.status").value("PAID")); // a retry works
    }

    @Test
    void aSlowPaymentIs503TooAndTheRetryReplaysTheSameAttempt() throws Exception {
        long id = checkoutOneMouse();
        PAYMENT.delay(1500); // longer than the 700 ms read timeout

        pay(id, "SUCCESS", token).andExpect(status().isServiceUnavailable());
        PAYMENT.delay(0);
        // The slow fake still finishes the request after Order gave up. Wait for it here, so it cannot leak into
        // the next test.
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (PAYMENT.all().isEmpty() && System.nanoTime() < deadline) {
            Thread.sleep(50);
        }

        // Payment did create the payment although Order never heard back. The retry uses the same key
        // (attempt 1 again), so Payment replays it instead of charging twice.
        pay(id, "SUCCESS", token).andExpect(jsonPath("$.status").value("PAID"));
        assertThat(PAYMENT.all()).hasSize(1);
    }

    @Test
    void tenPaysAtTheSameMomentChargeOnce() throws Exception {
        long id = checkoutOneMouse();

        List<Integer> statuses = runAtOnce(10, () -> pay(id, "SUCCESS", token));

        // A thread that starts after the first one has finished sees a PAID order and gets 409 (not payable). That is
        // correct, and on a slow machine it happens, so 409 is allowed. What must hold: at least one 200, only one charge.
        assertThat(statuses).isNotEmpty().allMatch(s -> s == 200 || s == 409);
        assertThat(statuses).contains(200);
        assertThat(PAYMENT.all()).hasSize(1);
        assertThat(statusOf(id)).isEqualTo("PAID");
        assertThat(PAYMENT.refundCalls()).isZero();
    }

    @Test
    void tenIdenticalDeclinesAtTheSameMomentCountAsOneAttempt() throws Exception {
        long id = checkoutOneMouse();

        List<Integer> statuses = runAtOnce(10, () -> pay(id, "DECLINED", token));

        assertThat(statuses).containsOnly(200);
        assertThat(jdbc.queryForObject("SELECT failed_attempts FROM orders WHERE id = ?", Integer.class, id))
                .isEqualTo(1);
        assertThat(statusOf(id)).isEqualTo("PENDING_PAYMENT");
    }

    @Test
    void aDeclineCountsOnlyIfItIsTheNextAttemptInLine() {
        long id = insertOrder(customer, "PENDING_PAYMENT");
        jdbc.update("UPDATE orders SET failed_attempts = 2 WHERE id = ?", id);

        assertThat(orderRepository.markDeclined(id, 1)).isZero(); // a late repeat of an old attempt
        assertThat(orderRepository.markDeclined(id, 2)).isZero(); // the same attempt again
        assertThat(orderRepository.markDeclined(id, 4)).isZero(); // an attempt that skips one
        assertThat(jdbc.queryForObject("SELECT failed_attempts FROM orders WHERE id = ?", Integer.class, id))
                .isEqualTo(2);
        assertThat(orderRepository.markDeclined(id, 3)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT failed_attempts FROM orders WHERE id = ?", Integer.class, id))
                .isEqualTo(3);
    }

    // ---- webhook ----

    @Test
    void aSignedWebhookFinishesADelayedPayment() throws Exception {
        long id = checkoutOneMouse();
        pay(id, "DELAYED", token);
        long paymentId = PAYMENT.byKey("order-" + id + "-attempt-1").id();
        PAYMENT.complete(paymentId);

        webhook(TestWebhook.succeededBody(paymentId, id)).andExpect(status().isOk());

        show(id).andExpect(jsonPath("$.status").value("PAID")).andExpect(jsonPath("$.paymentPending").value(false));
        assertThat(eventCount(paymentId)).isEqualTo(1);
        assertThat(PAYMENT.refundCalls()).isZero();
    }

    @Test
    void theSameWebhookTwiceChangesTheOrderOnce() throws Exception {
        long id = checkoutOneMouse();
        pay(id, "DELAYED", token);
        long paymentId = PAYMENT.byKey("order-" + id + "-attempt-1").id();
        PAYMENT.complete(paymentId);
        String body = TestWebhook.succeededBody(paymentId, id);

        webhook(body).andExpect(status().isOk());
        // The customer cancels the paid order: it is REFUNDED. A repeat of the old event must not touch it.
        cancel(id, token).andExpect(jsonPath("$.status").value("REFUNDED"));
        assertThat(PAYMENT.refundCalls()).isEqualTo(1);

        webhook(body).andExpect(status().isOk());

        assertThat(statusOf(id)).isEqualTo("REFUNDED");
        assertThat(PAYMENT.refundCalls()).isEqualTo(1); // the repeat did not trigger a "late payment" refund
        assertThat(eventCount(paymentId)).isEqualTo(1);
    }

    @Test
    void tenCopiesOfTheSameWebhookAtTheSameMomentAreAllAnsweredAndApplyOnce() throws Exception {
        long id = checkoutOneMouse();
        pay(id, "DELAYED", token);
        long paymentId = PAYMENT.byKey("order-" + id + "-attempt-1").id();
        PAYMENT.complete(paymentId);
        String body = TestWebhook.succeededBody(paymentId, id);

        List<Integer> statuses = runAtOnce(10, () -> webhook(body));

        assertThat(statuses).containsOnly(200);
        assertThat(statusOf(id)).isEqualTo("PAID");
        assertThat(eventCount(paymentId)).isEqualTo(1);
        assertThat(PAYMENT.refundCalls()).isZero();
    }

    @Test
    void aWrongSignatureGets401AndChangesNothing() throws Exception {
        long id = checkoutOneMouse();
        pay(id, "DELAYED", token);
        long paymentId = PAYMENT.byKey("order-" + id + "-attempt-1").id();
        String body = TestWebhook.succeededBody(paymentId, id);
        String timestamp = TestWebhook.now();

        webhookRaw(body, timestamp, TestWebhook.signature("another-secret-0123456789", timestamp, body))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
        // A body changed after signing.
        webhookRaw(body.replace("\"orderId\":" + id, "\"orderId\":" + (id + 1)), timestamp,
                TestWebhook.signature(TestWebhook.SECRET, timestamp, body)).andExpect(status().isUnauthorized());
        // No headers at all, and a header that is not hex.
        mockMvc.perform(post(EVENTS).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        webhookRaw(body, timestamp, "zz").andExpect(status().isUnauthorized());

        assertThat(statusOf(id)).isEqualTo("PENDING_PAYMENT");
        assertThat(eventCount(paymentId)).isZero();
    }

    @Test
    void anOldOrFutureTimestampGets401EvenWithAValidSignature() throws Exception {
        long id = checkoutOneMouse();
        pay(id, "DELAYED", token);
        long paymentId = PAYMENT.byKey("order-" + id + "-attempt-1").id();
        String body = TestWebhook.succeededBody(paymentId, id);

        for (String timestamp : new String[] {TestWebhook.secondsAgo(301), TestWebhook.secondsAgo(3600),
                TestWebhook.secondsAgo(-301)}) {
            webhookRaw(body, timestamp, TestWebhook.signature(TestWebhook.SECRET, timestamp, body))
                    .andExpect(status().isUnauthorized());
        }

        assertThat(statusOf(id)).isEqualTo("PENDING_PAYMENT");
        assertThat(eventCount(paymentId)).isZero();
    }

    @Test
    void aSignedButBrokenBodyGets400() throws Exception {
        int before = totalEvents();
        webhook("not json").andExpect(status().isBadRequest());
        webhook("{\"eventId\":\"x\"}").andExpect(status().isBadRequest());
        webhook("{\"eventId\":\"\",\"paymentId\":1,\"orderId\":1,\"type\":\"PAYMENT_SUCCEEDED\"}")
                .andExpect(status().isBadRequest());
        assertThat(totalEvents()).isEqualTo(before);
    }

    @Test
    void anUnknownEventTypeOrOrderIsAnsweredButNotApplied() throws Exception {
        long id = checkoutOneMouse();
        webhook(TestWebhook.body("pay-1-SOMETHING_ELSE", 1, id, "SOMETHING_ELSE")).andExpect(status().isOk());
        webhook(TestWebhook.succeededBody(5, 987654321L)).andExpect(status().isOk());

        assertThat(statusOf(id)).isEqualTo("PENDING_PAYMENT");
        assertThat(PAYMENT.refundCalls()).isZero();
    }

    @Test
    void aPaymentThatSucceedsAfterTheOrderWasCancelledIsRefunded() throws Exception {
        long id = checkoutOneMouse();
        pay(id, "DELAYED", token);
        long paymentId = PAYMENT.byKey("order-" + id + "-attempt-1").id();
        PAYMENT.complete(paymentId);
        // What the timeout job of #107 would do: the order was given up while the payment was still pending.
        jdbc.update("UPDATE orders SET status = 'CANCELLED', payment_pending = FALSE WHERE id = ?", id);

        webhook(TestWebhook.succeededBody(paymentId, id)).andExpect(status().isOk());

        assertThat(statusOf(id)).isEqualTo("CANCELLED");
        assertThat(PAYMENT.byKey("order-" + id + "-attempt-1").status()).isEqualTo("REFUNDED");
    }

    @Test
    void ifTheLateRefundFailsTheWebhookIs503SoPaymentRetriesAndTheEventIsNotRemembered() throws Exception {
        long id = checkoutOneMouse();
        pay(id, "DELAYED", token);
        long paymentId = PAYMENT.byKey("order-" + id + "-attempt-1").id();
        PAYMENT.complete(paymentId);
        jdbc.update("UPDATE orders SET status = 'CANCELLED', payment_pending = FALSE WHERE id = ?", id);
        String body = TestWebhook.succeededBody(paymentId, id);

        PAYMENT.failWith(500);
        webhook(body).andExpect(status().isServiceUnavailable());
        PAYMENT.failWith(0);
        assertThat(eventCount(paymentId)).isZero();

        webhook(body).andExpect(status().isOk()); // the retry
        assertThat(PAYMENT.byKey("order-" + id + "-attempt-1").status()).isEqualTo("REFUNDED");
        assertThat(eventCount(paymentId)).isEqualTo(1);
    }

    // ---- cancel and refund ----

    @Test
    void cancellingAPaidOrderRefundsFirstThenGivesTheStockBackAndWorksOnlyOnce() throws Exception {
        long id = checkoutOneMouse();
        pay(id, "SUCCESS", token);
        assertThat(CATALOG.stockOf(1)).isEqualTo(19);

        cancel(id, token).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("REFUNDED"));

        assertThat(PAYMENT.byKey("order-" + id + "-attempt-1").status()).isEqualTo("REFUNDED");
        assertThat(CATALOG.stockOf(1)).isEqualTo(20);
        cancel(id, token).andExpect(status().isConflict());
        assertThat(PAYMENT.refundCalls()).isEqualTo(1);
    }

    @Test
    void ifPaymentIsDownACancelOfAPaidOrderIs503AndTheOrderStaysPaid() throws Exception {
        long id = checkoutOneMouse();
        pay(id, "SUCCESS", token);
        PAYMENT.failWith(500);

        cancel(id, token).andExpect(status().isServiceUnavailable());
        PAYMENT.failWith(0);

        assertThat(statusOf(id)).isEqualTo("PAID");
        assertThat(CATALOG.stockOf(1)).isEqualTo(19); // no refund, so no stock back
        cancel(id, token).andExpect(jsonPath("$.status").value("REFUNDED")); // a retry works
    }

    @Test
    void ifCatalogFailsAfterTheRefundTheOrderStaysPaidAndTheRetrySucceeds() throws Exception {
        long id = checkoutOneMouse();
        pay(id, "SUCCESS", token);
        CATALOG.failWith(500);

        cancel(id, token).andExpect(status().isServiceUnavailable());
        CATALOG.failWith(0);

        assertThat(statusOf(id)).isEqualTo("PAID");
        assertThat(PAYMENT.byKey("order-" + id + "-attempt-1").status()).isEqualTo("REFUNDED");
        cancel(id, token).andExpect(jsonPath("$.status").value("REFUNDED")); // the refund repeats safely
        assertThat(CATALOG.stockOf(1)).isEqualTo(20);
    }

    @Test
    void aPaidOrderFromBeforeM5WasNeverChargedSoCancellingItAsksNoRefund() throws Exception {
        long id = insertOrder(customer, "PAID"); // what the migration makes of an old CONFIRMED order

        cancel(id, token).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("REFUNDED"));

        assertThat(PAYMENT.refundCalls()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "FAILED", "CANCELLED", "REFUNDED"})
    void anOrderInAnotherStateCannotBeCancelled(String state) throws Exception {
        long id = insertOrder(customer, state);

        cancel(id, token).andExpect(status().isConflict())
                .andExpect(jsonPath("$.title").value("Order cannot be cancelled"));

        assertThat(statusOf(id)).isEqualTo(state);
    }

    @Test
    void sixCancelsOfAPaidOrderAtTheSameMomentLetExactlyOneSucceed() throws Exception {
        long id = checkoutOneMouse();
        pay(id, "SUCCESS", token);

        List<Integer> statuses = runAtOnce(6, () -> cancel(id, token));

        assertThat(statuses.stream().filter(s -> s == 200)).hasSize(1);
        assertThat(statuses.stream().filter(s -> s == 409)).hasSize(5);
        assertThat(CATALOG.stockOf(1)).isEqualTo(20);
        assertThat(statusOf(id)).isEqualTo("REFUNDED");
    }

    // ---- reconciliation ----

    @Test
    void orderCanAskPaymentHowAnAttemptStands() throws Exception {
        long id = checkoutOneMouse();
        pay(id, "DELAYED", token);
        long paymentId = PAYMENT.byKey("order-" + id + "-attempt-1").id();

        assertThat(paymentClient.get(paymentId).status()).isEqualTo(PaymentResult.Status.PENDING);
        PAYMENT.complete(paymentId);
        assertThat(paymentClient.get(paymentId).status()).isEqualTo(PaymentResult.Status.SUCCEEDED);
        assertThat(paymentClient.refund(paymentId).status()).isEqualTo(PaymentResult.Status.REFUNDED);
        assertThat(paymentClient.refund(paymentId).status()).isEqualTo(PaymentResult.Status.REFUNDED);
    }

    @Test
    void paymentClientSendsTheIdempotencyKeyAndTheScenarioName() {
        PaymentResult first = paymentClient.create(77, customer, new BigDecimal("10.00"), PaymentScenario.SUCCESS, "k-1");
        PaymentResult again = paymentClient.create(77, customer, new BigDecimal("10.00"), PaymentScenario.SUCCESS, "k-1");

        assertThat(again.id()).isEqualTo(first.id());
        assertThat(PAYMENT.all()).hasSize(1);
    }

    // ---- helpers ----

    @FunctionalInterface
    private interface Call {
        ResultActions run() throws Exception;
    }

    private List<Integer> runAtOnce(int threads, Call call) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CountDownLatch ready = new CountDownLatch(threads);
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    return call.run().andReturn().getResponse().getStatus();
                }));
            }
            assertThat(ready.await(30, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> future : futures) {
                statuses.add(future.get(60, TimeUnit.SECONDS));
            }
            return statuses;
        } finally {
            pool.shutdownNow();
        }
    }

    private long checkoutOneMouse() throws Exception {
        CART.put(customer, 1, 1);
        return idOf(checkout().andExpect(status().isCreated()));
    }

    private ResultActions checkout() throws Exception {
        return mockMvc.perform(post(ORDERS).header(HttpHeaders.AUTHORIZATION, token)
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON).content(ADDRESS));
    }

    private static String scenario(String name) {
        return "{\"scenario\":\"" + name + "\"}";
    }

    private ResultActions pay(long id, String scenario, String bearer) throws Exception {
        return mockMvc.perform(post(ORDERS + "/" + id + "/pay").header(HttpHeaders.AUTHORIZATION, bearer)
                .contentType(MediaType.APPLICATION_JSON).content(scenario(scenario)));
    }

    private ResultActions cancel(long id, String bearer) throws Exception {
        return mockMvc.perform(post(ORDERS + "/" + id + "/cancel").header(HttpHeaders.AUTHORIZATION, bearer));
    }

    private ResultActions show(long id) throws Exception {
        return mockMvc.perform(get(ORDERS + "/" + id).header(HttpHeaders.AUTHORIZATION, token));
    }

    private ResultActions webhook(String body) throws Exception {
        String timestamp = TestWebhook.now();
        return webhookRaw(body, timestamp, TestWebhook.signature(TestWebhook.SECRET, timestamp, body));
    }

    private ResultActions webhookRaw(String body, String timestamp, String signature) throws Exception {
        return mockMvc.perform(post(EVENTS).contentType(MediaType.APPLICATION_JSON)
                .header("X-Webhook-Timestamp", timestamp).header("X-Webhook-Signature", signature).content(body));
    }

    private String statusOf(long id) {
        return jdbc.queryForObject("SELECT status FROM orders WHERE id = ?", String.class, id);
    }

    /** Stored events of this payment (the table is shared by the tests, payment ids are never reused). */
    private int eventCount(long paymentId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM payment_events WHERE event_id = ?", Integer.class,
                "pay-" + paymentId + "-PAYMENT_SUCCEEDED");
    }

    private int totalEvents() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM payment_events", Integer.class);
    }

    private long insertOrder(UUID owner, String status) {
        jdbc.update("INSERT INTO orders (customer_id, status, total, shipping_name, shipping_line1, shipping_city, "
                + "shipping_phone) VALUES (?, ?, 10.00, 'A', 'B', 'C', '0771234567')", owner.toString(), status);
        return jdbc.queryForObject("SELECT MAX(id) FROM orders", Long.class);
    }

    private static long idOf(ResultActions result) throws Exception {
        Number id = JsonPath.read(result.andReturn().getResponse().getContentAsString(), "$.id");
        return id.longValue();
    }
}

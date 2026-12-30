package io.store.payment.webhook;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import io.store.payment.TestJwtKeys;
import io.store.payment.payment.NewPayment;
import io.store.payment.payment.Payment;
import io.store.payment.payment.PaymentCompletionJob;
import io.store.payment.payment.PaymentService;
import io.store.payment.payment.Scenario;

/**
 * DELAYED payments finish after the delay and Order is told exactly once (ADR-0009). The completion job is run by
 * hand (the timer is off in tests), and age is simulated by moving created_at back, so no test waits for real time.
 */
@SpringBootTest
@Testcontainers
class PaymentCompletionIntegrationTest {

    private static final String SECRET = "completion-test-secret-0123456789";
    private static final AtomicLong ORDER_IDS = new AtomicLong(5000);
    private static final FakeReceiver RECEIVER = new FakeReceiver();

    @Container
    @ServiceConnection
    static MySQLContainer mysql = new MySQLContainer("mysql:8.4");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
        registry.add("payment.webhook.secret", () -> SECRET);
        registry.add("payment.webhook.order-url", RECEIVER::url);
        registry.add("payment.webhook.retry-delays", () -> "10ms,10ms,10ms");
    }

    @AfterAll
    static void stopReceiver() {
        RECEIVER.stop();
    }

    @Autowired
    private PaymentService service;

    @Autowired
    private PaymentCompletionJob job;

    @Autowired
    private JdbcTemplate jdbc;

    private Payment create(Scenario scenario) {
        return service.create(UUID.randomUUID().toString(),
                new NewPayment(ORDER_IDS.incrementAndGet(), UUID.randomUUID(), new BigDecimal("125.50"), scenario))
                .payment();
    }

    private void makeOlderThanTheDelay(long paymentId) {
        jdbc.update("UPDATE payments SET created_at = created_at - INTERVAL 1 HOUR WHERE id = ?", paymentId);
    }

    private static String eventId(long paymentId) {
        return "pay-" + paymentId + "-PAYMENT_SUCCEEDED";
    }

    private String statusOf(long paymentId) {
        return jdbc.queryForObject("SELECT status FROM payments WHERE id = ?", String.class, paymentId);
    }

    @Test
    void aDelayedPaymentIsLeftAloneBeforeTheDelayHasPassed() {
        Payment payment = create(Scenario.DELAYED);

        assertThat(job.runOnce()).isZero();

        assertThat(statusOf(payment.getId())).isEqualTo("PENDING");
        assertThat(RECEIVER.requestsFor(eventId(payment.getId()))).isEmpty();
    }

    @Test
    void aDelayedPaymentSucceedsAfterTheDelayAndOrderIsToldOnceWithAValidSignature() throws Exception {
        Payment payment = create(Scenario.DELAYED);
        makeOlderThanTheDelay(payment.getId());

        assertThat(job.runOnce()).isEqualTo(1);

        assertThat(statusOf(payment.getId())).isEqualTo("SUCCEEDED");
        assertThat(jdbc.queryForObject("SELECT outcome FROM transactions WHERE payment_id = ? AND type = 'CHARGE'",
                String.class, payment.getId())).isEqualTo("SUCCEEDED");
        // Still the order's one live payment: the row keeps its active_order_id.
        assertThat(jdbc.queryForObject("SELECT active_order_id FROM payments WHERE id = ?", Long.class,
                payment.getId())).isEqualTo(payment.getOrderId());

        Awaitility.await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(RECEIVER.requestsFor(eventId(payment.getId()))).hasSize(1));
        FakeReceiver.Received r = RECEIVER.requestsFor(eventId(payment.getId())).get(0);
        assertThat(r.body()).contains("\"orderId\":" + payment.getOrderId(), "\"type\":\"PAYMENT_SUCCEEDED\"");
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        assertThat(r.signature()).isEqualTo(HexFormat.of().formatHex(
                mac.doFinal((r.timestamp() + "." + r.body()).getBytes(StandardCharsets.UTF_8))));
    }

    @Test
    void aCompletedPaymentIsNotCompletedOrAnnouncedAgain() throws Exception {
        Payment payment = create(Scenario.DELAYED);
        makeOlderThanTheDelay(payment.getId());
        assertThat(job.runOnce()).isEqualTo(1);

        assertThat(job.runOnce()).isZero();
        assertThat(job.runOnce()).isZero();

        Awaitility.await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(RECEIVER.requestsFor(eventId(payment.getId()))).hasSize(1));
        Thread.sleep(300);
        assertThat(RECEIVER.requestsFor(eventId(payment.getId()))).hasSize(1);
    }

    @Test
    void tenJobRunsAtTheSameMomentCompleteAndAnnounceThePaymentExactlyOnce() throws Exception {
        Payment payment = create(Scenario.DELAYED);
        makeOlderThanTheDelay(payment.getId());

        ExecutorService pool = Executors.newFixedThreadPool(10);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Integer>> runs = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            runs.add(pool.submit(() -> {
                go.await();
                return job.runOnce();
            }));
        }
        go.countDown();
        int completedInTotal = 0;
        for (Future<Integer> run : runs) {
            completedInTotal += run.get();
        }
        pool.shutdown();

        assertThat(completedInTotal).isEqualTo(1);
        Awaitility.await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(RECEIVER.requestsFor(eventId(payment.getId()))).hasSize(1));
        Thread.sleep(300);
        assertThat(RECEIVER.requestsFor(eventId(payment.getId()))).hasSize(1);
    }

    @Test
    void aFailingOrderIsRetriedWithTheSameEventId() {
        Payment payment = create(Scenario.DELAYED);
        RECEIVER.failFirst(eventId(payment.getId()), 2);
        makeOlderThanTheDelay(payment.getId());

        job.runOnce();

        Awaitility.await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(RECEIVER.requestsFor(eventId(payment.getId()))).hasSize(3));
        assertThat(RECEIVER.requestsFor(eventId(payment.getId())).stream()
                .map(FakeReceiver.Received::body).distinct()).hasSize(1);
        // The payment itself does not depend on Order answering.
        assertThat(statusOf(payment.getId())).isEqualTo("SUCCEEDED");
    }

    @Test
    void successAndDeclinedPaymentsFinishAtOnceAndSendNoWebhook() throws Exception {
        Payment success = create(Scenario.SUCCESS);
        Payment declined = create(Scenario.DECLINED);
        makeOlderThanTheDelay(success.getId());
        makeOlderThanTheDelay(declined.getId());

        assertThat(job.runOnce()).isZero();

        Thread.sleep(200);
        assertThat(statusOf(success.getId())).isEqualTo("SUCCEEDED");
        assertThat(statusOf(declined.getId())).isEqualTo("FAILED");
        assertThat(RECEIVER.requestsFor(eventId(success.getId()))).isEmpty();
        assertThat(RECEIVER.requestsFor(eventId(declined.getId()))).isEmpty();
    }
}

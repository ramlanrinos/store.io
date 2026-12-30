package io.store.payment.payment;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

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

/**
 * The race tests of ADR-0009: requests that arrive at the SAME moment. Threads wait on a latch and start together, so
 * only the database's unique constraints can keep the result correct.
 */
@SpringBootTest
@Testcontainers
class PaymentConcurrencyIntegrationTest {

    @Container
    @ServiceConnection
    static MySQLContainer mysql = new MySQLContainer("mysql:8.4");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
    }

    @Autowired
    private PaymentService service;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void tenIdenticalRequestsCreateExactlyOnePayment() throws Exception {
        UUID customer = UUID.randomUUID();
        NewPayment request = new NewPayment(7001, customer, new BigDecimal("500.00"), Scenario.SUCCESS);
        List<Outcome> outcomes = runTogether(10, i -> () -> service.create("race-same-key", request));

        assertThat(outcomes).allMatch(o -> o.result != null && o.error == null);
        assertThat(outcomes.stream().filter(o -> o.result.created())).hasSize(1);
        assertThat(outcomes.stream().map(o -> o.result.payment().getId()).distinct()).hasSize(1);
        assertThat(count(7001)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM transactions", Integer.class)).isGreaterThanOrEqualTo(1);
    }

    @Test
    void tenIdenticalDeclinedRequestsAlsoCreateExactlyOnePayment() throws Exception {
        // A declined payment is never "live", so only the unique Idempotency-Key can stop duplicates here.
        UUID customer = UUID.randomUUID();
        NewPayment request = new NewPayment(7004, customer, new BigDecimal("500.00"), Scenario.DECLINED);
        List<Outcome> outcomes = runTogether(10, i -> () -> service.create("race-declined-key", request));

        assertThat(outcomes).allMatch(o -> o.result != null && o.error == null);
        assertThat(outcomes.stream().filter(o -> o.result.created())).hasSize(1);
        assertThat(count(7004)).isEqualTo(1);
    }

    @Test
    void tenDifferentKeysForOneOrderCreateExactlyOneLivePayment() throws Exception {
        UUID customer = UUID.randomUUID();
        List<Outcome> outcomes = runTogether(10, i -> () -> service.create("race-order-" + i,
                new NewPayment(7002, customer, new BigDecimal("500.00"), Scenario.SUCCESS)));

        assertThat(outcomes.stream().filter(o -> o.result != null)).hasSize(1);
        assertThat(outcomes.stream().filter(o -> o.error instanceof OrderAlreadyPaidException)).hasSize(9);
        assertThat(outcomes).allMatch(o -> o.result != null || o.error instanceof OrderAlreadyPaidException);
        assertThat(count(7002)).isEqualTo(1);
    }

    @Test
    void theSameKeyWithTwoDifferentRequestsAtOnceKeepsOnePaymentAndRefusesTheOther() throws Exception {
        UUID customer = UUID.randomUUID();
        List<Outcome> outcomes = runTogether(2, i -> () -> service.create("race-diff-key",
                new NewPayment(7003, customer, new BigDecimal(i == 0 ? "100.00" : "200.00"), Scenario.SUCCESS)));

        assertThat(outcomes.stream().filter(o -> o.result != null)).hasSize(1);
        assertThat(outcomes.stream().filter(o -> o.error instanceof IdempotencyKeyReusedException)).hasSize(1);
        assertThat(count(7003)).isEqualTo(1);
    }

    @Test
    void tenRefundsAtTheSameMomentWriteExactlyOneRefund() throws Exception {
        long paymentId = service.create("race-refund-key",
                new NewPayment(7101, UUID.randomUUID(), new BigDecimal("300.00"), Scenario.SUCCESS)).payment().getId();

        List<Outcome> outcomes = runTogether(10, i -> () -> new PaymentResult(service.refund(paymentId), false));

        // Every call is answered "refunded": one did the work, the other nine were repeats.
        assertThat(outcomes).allMatch(o -> o.result != null && o.error == null);
        assertThat(outcomes).allMatch(o -> o.result.payment().getStatus() == PaymentStatus.REFUNDED);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM transactions WHERE payment_id = ? AND type = 'REFUND'", Integer.class, paymentId))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM payments WHERE id = ?", String.class, paymentId))
                .isEqualTo("REFUNDED");
    }

    // ---- helpers ----

    private record Outcome(PaymentResult result, Throwable error) {
    }

    private interface TaskFactory {
        Callable<PaymentResult> task(int index);
    }

    /** Starts {@code n} tasks behind a latch so they all hit the service at the same moment. */
    private static List<Outcome> runTogether(int n, TaskFactory factory) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(n);
        CountDownLatch ready = new CountDownLatch(n);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Outcome>> futures = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            Callable<PaymentResult> task = factory.task(i);
            futures.add(pool.submit(() -> {
                ready.countDown();
                go.await();
                try {
                    return new Outcome(task.call(), null);
                } catch (Throwable t) {
                    return new Outcome(null, t);
                }
            }));
        }
        ready.await();
        go.countDown();
        List<Outcome> outcomes = new ArrayList<>();
        for (Future<Outcome> f : futures) {
            outcomes.add(f.get());
        }
        pool.shutdown();
        return outcomes;
    }

    private int count(long orderId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM payments WHERE order_id = ?", Integer.class, orderId);
    }
}

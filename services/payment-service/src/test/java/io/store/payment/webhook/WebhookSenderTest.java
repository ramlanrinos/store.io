package io.store.payment.webhook;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.json.JsonMapper;

/** The sender talking to a fake Order: signature on the wire, retries, giving up, and timeouts. */
class WebhookSenderTest {

    private static final String SECRET = "sender-test-secret-0123456789";
    private static FakeReceiver receiver;
    private static ExecutorService executor;

    @BeforeAll
    static void start() {
        receiver = new FakeReceiver();
        executor = Executors.newSingleThreadExecutor();
    }

    @AfterAll
    static void stop() {
        receiver.stop();
        executor.shutdownNow();
    }

    private static WebhookSender sender(Duration readTimeout, List<Duration> delays) {
        return new WebhookSender(new WebhookProperties(SECRET, receiver.url(), Duration.ofSeconds(2), readTimeout,
                delays), JsonMapper.builder().build(), executor);
    }

    private static PaymentEvent event(long paymentId) {
        return PaymentEvent.succeeded(paymentId, 900 + paymentId, Instant.parse("2026-12-30T10:00:00Z"));
    }

    /** The receiver's side of the check, written separately from the production signer on purpose. */
    private static String expectedSignature(String timestamp, String body) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal((timestamp + "." + body).getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void sendsTheEventSignedToTheEventsPath() throws Exception {
        PaymentEvent event = event(1);
        boolean delivered = sender(Duration.ofSeconds(5), List.of()).deliver(event);

        assertThat(delivered).isTrue();
        List<FakeReceiver.Received> requests = receiver.requestsFor(event.eventId());
        assertThat(requests).hasSize(1);
        FakeReceiver.Received r = requests.get(0);
        assertThat(r.path()).isEqualTo("/api/v1/internal/payment-events");
        assertThat(r.body()).contains("\"eventId\":\"pay-1-PAYMENT_SUCCEEDED\"", "\"paymentId\":1", "\"orderId\":901",
                "\"type\":\"PAYMENT_SUCCEEDED\"", "\"occurredAt\"");
        assertThat(r.signature()).isEqualTo(expectedSignature(r.timestamp(), r.body()));
        // The timestamp is fresh (Order rejects anything older than five minutes).
        assertThat(Long.parseLong(r.timestamp())).isBetween(Instant.now().getEpochSecond() - 30,
                Instant.now().getEpochSecond() + 30);
    }

    @Test
    void aWrongSecretOnTheReceiverSideDoesNotVerify() throws Exception {
        PaymentEvent event = event(2);
        sender(Duration.ofSeconds(5), List.of()).deliver(event);

        FakeReceiver.Received r = receiver.requestsFor(event.eventId()).get(0);
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec("not-the-shared-secret-000".getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String forged = HexFormat.of().formatHex(
                mac.doFinal((r.timestamp() + "." + r.body()).getBytes(StandardCharsets.UTF_8)));
        assertThat(r.signature()).isNotEqualTo(forged);
    }

    @Test
    void retriesAfterAServerErrorWithTheSameEventIdAndBody() {
        PaymentEvent event = event(3);
        receiver.failFirst(event.eventId(), 2);

        boolean delivered = sender(Duration.ofSeconds(5), List.of(Duration.ofMillis(10), Duration.ofMillis(10),
                Duration.ofMillis(10))).deliver(event);

        assertThat(delivered).isTrue();
        List<FakeReceiver.Received> requests = receiver.requestsFor(event.eventId());
        assertThat(requests).hasSize(3);
        assertThat(requests.stream().map(FakeReceiver.Received::body).distinct()).hasSize(1);
    }

    @Test
    void givesUpAfterTheLastAttempt() {
        PaymentEvent event = event(4);
        receiver.failFirst(event.eventId(), 100);

        boolean delivered = sender(Duration.ofSeconds(5), List.of(Duration.ofMillis(10), Duration.ofMillis(10),
                Duration.ofMillis(10))).deliver(event);

        assertThat(delivered).isFalse();
        // Three waits mean four attempts, not more.
        assertThat(receiver.requestsFor(event.eventId())).hasSize(4);
    }

    @Test
    void aReceiverThatNeverAnswersIsCutOffByTheReadTimeout() {
        PaymentEvent event = event(5);
        receiver.hangFor(2500);
        try {
            long start = System.nanoTime();
            boolean delivered = sender(Duration.ofMillis(300), List.of(Duration.ofMillis(10))).deliver(event);
            Duration took = Duration.ofNanos(System.nanoTime() - start);

            assertThat(delivered).isFalse();
            assertThat(receiver.requestsFor(event.eventId())).hasSize(2);
            // Two attempts of about 300 ms each. Without a timeout this would take 5 seconds or more.
            assertThat(took).isLessThan(Duration.ofSeconds(2));
        } finally {
            receiver.hangFor(0);
        }
    }

    @Test
    void anUnreachableReceiverIsNotAnError() {
        WebhookSender sender = new WebhookSender(new WebhookProperties(SECRET, "http://127.0.0.1:1",
                Duration.ofMillis(300), Duration.ofSeconds(1), List.of(Duration.ofMillis(10))),
                JsonMapper.builder().build(), executor);

        assertThat(sender.deliver(event(6))).isFalse();
    }
}

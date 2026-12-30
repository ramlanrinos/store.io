package io.store.order.web;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

import io.store.order.TestWebhook;
import io.store.order.client.PaymentProperties;

/** The signature and the five-minute window, with a fixed clock so the edges are exact. */
class WebhookVerifierTest {

    private static final String BODY = "{\"eventId\":\"pay-1-PAYMENT_SUCCEEDED\"}";
    private static final Instant NOW = Instant.parse("2026-12-30T10:00:00Z");

    private final WebhookVerifier verifier = new WebhookVerifier(
            new PaymentProperties("http://payment:8080", null, null, TestWebhook.SECRET, null),
            Clock.fixed(NOW, ZoneOffset.UTC));

    private String ts(long secondsFromNow) {
        return String.valueOf(NOW.getEpochSecond() + secondsFromNow);
    }

    private void verify(String timestamp, String secret, String body) {
        verifier.verify(timestamp, TestWebhook.signature(secret, timestamp, body), body);
    }

    @Test
    void aFreshCorrectlySignedMessagePasses() {
        assertThatCode(() -> verify(ts(0), TestWebhook.SECRET, BODY)).doesNotThrowAnyException();
    }

    @Test
    void theEdgeOfTheFiveMinuteWindowPassesAndOneSecondMoreDoesNot() {
        assertThatCode(() -> verify(ts(-300), TestWebhook.SECRET, BODY)).doesNotThrowAnyException();
        assertThatCode(() -> verify(ts(300), TestWebhook.SECRET, BODY)).doesNotThrowAnyException();
        assertThatThrownBy(() -> verify(ts(-301), TestWebhook.SECRET, BODY)).isInstanceOf(InvalidWebhookException.class);
        assertThatThrownBy(() -> verify(ts(301), TestWebhook.SECRET, BODY)).isInstanceOf(InvalidWebhookException.class);
    }

    @Test
    void aWrongSecretAChangedBodyOrAChangedTimestampIsRefused() {
        assertThatThrownBy(() -> verify(ts(0), "another-secret-0123456789", BODY))
                .isInstanceOf(InvalidWebhookException.class);
        String signature = TestWebhook.signature(TestWebhook.SECRET, ts(0), BODY);
        assertThatThrownBy(() -> verifier.verify(ts(0), signature, BODY + " "))
                .isInstanceOf(InvalidWebhookException.class);
        // An old valid message cannot be replayed with a new timestamp: the timestamp is part of the signed text.
        String oldSignature = TestWebhook.signature(TestWebhook.SECRET, ts(-3600), BODY);
        assertThatThrownBy(() -> verifier.verify(ts(0), oldSignature, BODY))
                .isInstanceOf(InvalidWebhookException.class);
    }

    @Test
    void missingOrMalformedHeadersAreRefused() {
        assertThatThrownBy(() -> verifier.verify(null, "abcd", BODY)).isInstanceOf(InvalidWebhookException.class);
        assertThatThrownBy(() -> verifier.verify(ts(0), null, BODY)).isInstanceOf(InvalidWebhookException.class);
        assertThatThrownBy(() -> verifier.verify("yesterday", "abcd", BODY)).isInstanceOf(InvalidWebhookException.class);
        assertThatThrownBy(() -> verifier.verify(ts(0), "not-hex!", BODY)).isInstanceOf(InvalidWebhookException.class);
        assertThatThrownBy(() -> verifier.verify(ts(0), "", BODY)).isInstanceOf(InvalidWebhookException.class);
    }
}

package io.store.payment.webhook;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** The signature is what lets Order trust a webhook (ADR-0009). */
class WebhookSignerTest {

    private static final String SECRET = "test-secret-value-123";
    private static final String BODY = "{\"eventId\":\"pay-1-PAYMENT_SUCCEEDED\"}";

    @Test
    void matchesAnIndependentHmacSha256() {
        // Computed outside Java with: printf '%s' '1700000000.<body>' | openssl dgst -sha256 -hmac 'test-secret-value-123'
        assertThat(WebhookSigner.sign(SECRET, "1700000000", BODY))
                .isEqualTo("ef9a2969740b859710c066044cce4cea7a7bbd1ebb2566afcc2a6ce41dac8b5f");
    }

    @Test
    void isTheSameForTheSameInput() {
        assertThat(WebhookSigner.sign(SECRET, "1700000000", BODY)).isEqualTo(WebhookSigner.sign(SECRET, "1700000000", BODY));
    }

    @Test
    void aWrongSecretGivesADifferentSignature() {
        assertThat(WebhookSigner.sign("another-secret-value-9", "1700000000", BODY))
                .isNotEqualTo(WebhookSigner.sign(SECRET, "1700000000", BODY));
    }

    @Test
    void aChangedBodyGivesADifferentSignature() {
        assertThat(WebhookSigner.sign(SECRET, "1700000000", BODY.replace("pay-1", "pay-2")))
                .isNotEqualTo(WebhookSigner.sign(SECRET, "1700000000", BODY));
    }

    @Test
    void aChangedTimestampGivesADifferentSignature() {
        // This is why an old message cannot be replayed with a fresh timestamp.
        assertThat(WebhookSigner.sign(SECRET, "1700000001", BODY))
                .isNotEqualTo(WebhookSigner.sign(SECRET, "1700000000", BODY));
    }
}

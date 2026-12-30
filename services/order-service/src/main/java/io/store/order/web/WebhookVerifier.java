package io.store.order.web;

import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import io.store.order.client.PaymentProperties;

/**
 * Checks that a webhook really comes from Payment and is fresh (ADR-0009). Payment signs {@code timestamp + "." +
 * body} with HMAC-SHA256 and the shared secret. The timestamp is inside the signed text, so an old valid message
 * cannot be replayed with a new timestamp, and a message older than five minutes is refused. The signatures are
 * compared in constant time. JDK only, no library.
 */
@Component
public class WebhookVerifier {

    static final Duration MAX_AGE = Duration.ofMinutes(5);

    private final byte[] secret;
    private final Clock clock;

    @Autowired
    WebhookVerifier(PaymentProperties properties) {
        this(properties, Clock.systemUTC());
    }

    WebhookVerifier(PaymentProperties properties, Clock clock) {
        this.secret = properties.webhookSecret().getBytes(StandardCharsets.UTF_8);
        this.clock = clock;
    }

    /** @throws InvalidWebhookException if anything is wrong; the reason is for the log, never sent to the caller */
    public void verify(String timestampHeader, String signatureHeader, String body) {
        if (timestampHeader == null || signatureHeader == null) {
            throw new InvalidWebhookException("Missing webhook headers.");
        }
        long seconds;
        try {
            seconds = Long.parseLong(timestampHeader.trim());
        } catch (NumberFormatException e) {
            throw new InvalidWebhookException("Malformed webhook timestamp.");
        }
        // Check the signature first, so a stranger learns nothing about the time window.
        byte[] expected = sign(timestampHeader.trim(), body);
        byte[] given;
        try {
            given = HexFormat.of().parseHex(signatureHeader.trim());
        } catch (IllegalArgumentException e) {
            throw new InvalidWebhookException("Malformed webhook signature.");
        }
        if (!MessageDigest.isEqual(expected, given)) {
            throw new InvalidWebhookException("Webhook signature does not match.");
        }
        Duration age = Duration.between(Instant.ofEpochSecond(seconds), clock.instant()).abs();
        if (age.compareTo(MAX_AGE) > 0) {
            throw new InvalidWebhookException("Webhook timestamp is outside the allowed window.");
        }
    }

    private byte[] sign(String timestamp, String body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal((timestamp + "." + body).getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException(e);
        }
    }
}

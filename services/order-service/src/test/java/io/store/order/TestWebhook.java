package io.store.order;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HexFormat;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Builds webhook requests the way Payment does, written separately from the code under test. */
public final class TestWebhook {

    /** Same as payment.webhook-secret in src/test/resources/application.properties. */
    public static final String SECRET = "test-webhook-secret-0123456789";

    private TestWebhook() {
    }

    public static String body(String eventId, long paymentId, long orderId, String type) {
        return "{\"eventId\":\"" + eventId + "\",\"paymentId\":" + paymentId + ",\"orderId\":" + orderId
                + ",\"type\":\"" + type + "\",\"occurredAt\":\"" + Instant.now() + "\"}";
    }

    public static String succeededBody(long paymentId, long orderId) {
        return body("pay-" + paymentId + "-PAYMENT_SUCCEEDED", paymentId, orderId, "PAYMENT_SUCCEEDED");
    }

    public static String signature(String secret, String timestamp, String body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal((timestamp + "." + body).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static String now() {
        return String.valueOf(Instant.now().getEpochSecond());
    }

    public static String secondsAgo(long seconds) {
        return String.valueOf(Instant.now().getEpochSecond() - seconds);
    }
}

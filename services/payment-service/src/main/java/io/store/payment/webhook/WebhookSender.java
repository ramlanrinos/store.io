package io.store.payment.webhook;

import java.net.http.HttpClient;
import java.time.Instant;
import java.util.List;
import java.time.Duration;
import java.util.concurrent.ExecutorService;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import tools.jackson.databind.json.JsonMapper;

/**
 * Sends a payment event to Order: {@code POST /api/v1/internal/payment-events}, signed (see {@link WebhookSigner}).
 * If Order does not answer with success, it tries again after growing waits. Every attempt carries the same body and
 * the same {@code eventId}, so Order can recognise a repeat. Only the signature timestamp is fresh on each attempt,
 * because Order rejects timestamps older than five minutes. Retries live in memory (ADR-0009): if Payment restarts
 * in the middle, Order catches up through reconciliation.
 */
@Component
public class WebhookSender {

    static final String PATH = "/api/v1/internal/payment-events";
    private static final Logger log = LoggerFactory.getLogger(WebhookSender.class);

    private final WebhookProperties properties;
    private final JsonMapper mapper;
    private final ExecutorService executor;
    private final RestClient client;

    WebhookSender(WebhookProperties properties, JsonMapper mapper, ExecutorService webhookExecutor) {
        this.properties = properties;
        this.mapper = mapper;
        this.executor = webhookExecutor;
        // Timeouts on every outgoing call: without them a hung Order would hold our thread forever.
        HttpClient http = HttpClient.newBuilder().connectTimeout(properties.connectTimeout()).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(properties.readTimeout());
        this.client = RestClient.builder().requestFactory(factory).baseUrl(properties.orderUrl()).build();
    }

    /** Delivers in the background so the caller does not wait for retries. */
    public void sendAsync(PaymentEvent event) {
        executor.execute(() -> deliver(event));
    }

    /** Tries up to (number of retry delays + 1) times. Returns true as soon as Order answers with a 2xx status. */
    public boolean deliver(PaymentEvent event) {
        String body = mapper.writeValueAsString(event);
        List<Duration> delays = properties.retryDelays();
        for (int attempt = 0; attempt <= delays.size(); attempt++) {
            if (attempt > 0 && !pause(delays.get(attempt - 1))) {
                return false;
            }
            try {
                String timestamp = String.valueOf(Instant.now().getEpochSecond());
                client.post().uri(PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Webhook-Timestamp", timestamp)
                        .header("X-Webhook-Signature", WebhookSigner.sign(properties.secret(), timestamp, body))
                        .body(body)
                        .retrieve()
                        .toBodilessEntity();
                log.info("Webhook {} delivered on attempt {}", event.eventId(), attempt + 1);
                return true;
            } catch (RestClientException e) {
                log.warn("Webhook {} attempt {} of {} failed: {}", event.eventId(), attempt + 1,
                        delays.size() + 1, e.getMessage());
            }
        }
        log.error("Webhook {} was not delivered after {} attempts. Order will learn the outcome by reconciliation.",
                event.eventId(), delays.size() + 1);
        return false;
    }

    private static boolean pause(Duration wait) {
        try {
            Thread.sleep(wait);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}

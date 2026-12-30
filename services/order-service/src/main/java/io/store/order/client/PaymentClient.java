package io.store.order.client;

import java.math.BigDecimal;
import java.util.UUID;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import io.store.order.order.PaymentScenario;
import io.store.order.security.InternalProperties;

/**
 * Talks to Payment's internal API (ADR-0009) with the shared key. The amount always comes from Order's own stored
 * total. Every call has a connect and a read timeout. Creating a payment is idempotent per Idempotency-Key and
 * refunding is idempotent per payment, so a repeat is safe.
 */
@Component
@EnableConfigurationProperties(PaymentProperties.class)
public class PaymentClient {

    private static final String SERVICE = "Payment";
    private static final String PATH = "/api/v1/internal/payments";

    private final RestClient rest;

    public PaymentClient(PaymentProperties properties, InternalProperties internal) {
        this.rest = InternalRestClients.build(properties.url(), properties.connectTimeout(),
                properties.readTimeout(), internal.apiKey());
    }

    /**
     * Starts one payment attempt.
     *
     * @throws PaymentRejectedException if the order already has a live payment or the key was used differently
     * @throws DependencyUnavailableException if Payment cannot be reached in time or answers unexpectedly
     */
    public PaymentResult create(long orderId, UUID customerId, BigDecimal amount, PaymentScenario scenario,
            String idempotencyKey) {
        try {
            return rest.post().uri(PATH).contentType(MediaType.APPLICATION_JSON)
                    .header("Idempotency-Key", idempotencyKey)
                    .body(new CreateRequest(orderId, customerId, amount, scenario))
                    .exchange((request, response) -> {
                        int status = response.getStatusCode().value();
                        if (status == 200 || status == 201) {
                            return readResult(response.bodyTo(PaymentResult.class));
                        }
                        if (status == 409 || status == 422) {
                            throw new PaymentRejectedException("Payment refused this attempt (" + status + ").");
                        }
                        throw new DependencyUnavailableException(SERVICE, "Payment answered " + status + ".", null);
                    });
        } catch (RestClientException e) {
            throw new DependencyUnavailableException(SERVICE, "Payment could not be reached.", e);
        }
    }

    /** Asks how a payment stands (reconciliation). */
    public PaymentResult get(long paymentId) {
        try {
            return rest.get().uri(PATH + "/{id}", paymentId)
                    .exchange((request, response) -> {
                        int status = response.getStatusCode().value();
                        if (status == 200) {
                            return readResult(response.bodyTo(PaymentResult.class));
                        }
                        throw new DependencyUnavailableException(SERVICE, "Payment answered " + status + ".", null);
                    });
        } catch (RestClientException e) {
            throw new DependencyUnavailableException(SERVICE, "Payment could not be reached.", e);
        }
    }

    /** Refunds a payment in full. Safe to repeat: a refunded payment answers 200 again. */
    public PaymentResult refund(long paymentId) {
        try {
            return rest.post().uri(PATH + "/{id}/refund", paymentId)
                    .exchange((request, response) -> {
                        int status = response.getStatusCode().value();
                        if (status == 200) {
                            return readResult(response.bodyTo(PaymentResult.class));
                        }
                        throw new DependencyUnavailableException(SERVICE, "Payment answered " + status + ".", null);
                    });
        } catch (RestClientException e) {
            throw new DependencyUnavailableException(SERVICE, "Payment could not be reached.", e);
        }
    }

    private static PaymentResult readResult(PaymentResult result) {
        if (result == null || result.status() == null) {
            throw new DependencyUnavailableException(SERVICE, "Payment sent an empty answer.", null);
        }
        return result;
    }

    record CreateRequest(long orderId, UUID customerId, BigDecimal amount, PaymentScenario scenario) {
    }
}

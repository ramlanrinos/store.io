package io.store.order.client;

import java.util.List;
import java.util.UUID;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import io.store.order.security.InternalProperties;

/**
 * Talks to Cart's internal API (ADR-0008) with the shared key. Both calls have a connect and a read timeout.
 * Anything that goes wrong becomes {@link DependencyUnavailableException}.
 */
@Component
@EnableConfigurationProperties(CartProperties.class)
public class CartClient {

    private static final String SERVICE = "Cart";

    private final RestClient rest;

    public CartClient(CartProperties properties, InternalProperties internal) {
        this.rest = InternalRestClients.build(properties.url(), properties.connectTimeout(),
                properties.readTimeout(), internal.apiKey());
    }

    /** The customer's cart items (an empty list for an empty cart). */
    public List<CartLine> items(UUID customerId) {
        try {
            CartAnswer answer = rest.get().uri("/api/v1/internal/carts/{id}", customerId).retrieve()
                    .body(CartAnswer.class);
            if (answer == null || answer.items() == null) {
                throw new DependencyUnavailableException(SERVICE, "Cart sent an empty answer.", null);
            }
            return List.copyOf(answer.items());
        } catch (RestClientException e) {
            throw new DependencyUnavailableException(SERVICE, "Cart could not be reached.", e);
        }
    }

    /** Empties the customer's cart. Safe to repeat. */
    public void clear(UUID customerId) {
        try {
            rest.delete().uri("/api/v1/internal/carts/{id}", customerId).retrieve().toBodilessEntity();
        } catch (RestClientException e) {
            throw new DependencyUnavailableException(SERVICE, "Cart could not be reached.", e);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record CartAnswer(List<CartLine> items) {
    }
}

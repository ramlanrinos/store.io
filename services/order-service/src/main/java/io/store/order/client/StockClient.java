package io.store.order.client;

import java.util.List;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import io.store.order.security.InternalProperties;

/**
 * Talks to Catalog's internal stock API (ADR-0008) with the shared key. Reserving and releasing are idempotent
 * per order in Catalog, so a repeat is safe. Both calls have a connect and a read timeout.
 */
@Component
@EnableConfigurationProperties(CatalogProperties.class)
public class StockClient {

    private static final String SERVICE = "Catalog";
    private static final String PATH = "/api/v1/internal/stock/reservations";

    private final RestClient rest;

    public StockClient(CatalogProperties properties, InternalProperties internal) {
        this.rest = InternalRestClients.build(properties.url(), properties.connectTimeout(),
                properties.readTimeout(), internal.apiKey());
    }

    /**
     * Reserves all items for this order, or none. Returns the lines with Catalog's name and price.
     *
     * @throws InsufficientStockException if some products are short (nothing is reserved then)
     * @throws DependencyUnavailableException if Catalog cannot be reached in time or answers unexpectedly
     */
    public List<ReservedLine> reserve(long orderId, List<StockItem> items) {
        try {
            return rest.post().uri(PATH).contentType(MediaType.APPLICATION_JSON)
                    .body(new ReserveRequest(orderId, items))
                    .exchange((request, response) -> {
                        int status = response.getStatusCode().value();
                        if (status == 200 || status == 201) {
                            ReserveAnswer answer = response.bodyTo(ReserveAnswer.class);
                            if (answer == null || answer.items() == null) {
                                throw new DependencyUnavailableException(SERVICE, "Catalog sent an empty answer.", null);
                            }
                            return answer.items();
                        }
                        if (status == 409) {
                            Problem problem = response.bodyTo(Problem.class);
                            if (problem != null && "Insufficient stock".equals(problem.title())
                                    && problem.errors() != null) {
                                throw new InsufficientStockException(problem.errors());
                            }
                        }
                        throw new DependencyUnavailableException(SERVICE, "Catalog answered " + status + ".", null);
                    });
        } catch (RestClientException e) {
            throw new DependencyUnavailableException(SERVICE, "Catalog could not be reached.", e);
        }
    }

    /** Gives the order's reserved stock back. Safe to repeat; an unknown order is not an error. */
    public void release(long orderId) {
        try {
            rest.delete().uri(PATH + "/{id}", orderId).retrieve().toBodilessEntity();
        } catch (RestClientException e) {
            throw new DependencyUnavailableException(SERVICE, "Catalog could not be reached.", e);
        }
    }

    record ReserveRequest(long orderId, List<StockItem> items) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ReserveAnswer(List<ReservedLine> items) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Problem(String title, List<ShortItem> errors) {
    }
}

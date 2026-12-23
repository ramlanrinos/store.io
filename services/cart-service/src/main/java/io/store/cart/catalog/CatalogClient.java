package io.store.cart.catalog;

import java.net.http.HttpClient;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Asks Catalog's public API about products. Both calls have a connect and a read timeout. Anything that goes wrong
 * (not reachable, too slow, a 5xx, an unexpected answer) becomes {@link CatalogUnavailableException}.
 */
@Component
@EnableConfigurationProperties(CatalogProperties.class)
public class CatalogClient {

    /** Catalog accepts at most 50 ids per request. */
    static final int BATCH_SIZE = 50;

    private final RestClient rest;

    public CatalogClient(CatalogProperties properties) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(properties.connectTimeout()).build());
        factory.setReadTimeout(properties.readTimeout());
        this.rest = RestClient.builder().baseUrl(properties.url()).requestFactory(factory).build();
    }

    /** One active product, or empty if Catalog says it does not exist (or is no longer sold). */
    public Optional<CatalogProduct> findProduct(long id) {
        try {
            return rest.get().uri("/api/v1/products/{id}", id)
                    .exchange((request, response) -> {
                        if (response.getStatusCode().value() == 404) {
                            return Optional.<CatalogProduct>empty();
                        }
                        if (response.getStatusCode().isError()) {
                            throw new CatalogUnavailableException(
                                    "Catalog answered " + response.getStatusCode().value(), null);
                        }
                        return Optional.ofNullable(response.bodyTo(CatalogProduct.class));
                    });
        } catch (RestClientException e) {
            throw new CatalogUnavailableException("Catalog could not be reached.", e);
        }
    }

    /** The active products among these ids, by id. A product that is missing from the answer is not available. */
    public Map<Long, CatalogProduct> findProducts(List<Long> ids) {
        Map<Long, CatalogProduct> found = new HashMap<>();
        for (int from = 0; from < ids.size(); from += BATCH_SIZE) {
            List<Long> batch = ids.subList(from, Math.min(from + BATCH_SIZE, ids.size()));
            String idList = batch.stream().map(String::valueOf).collect(Collectors.joining(","));
            try {
                CatalogPage page = rest.get()
                        .uri(uri -> uri.path("/api/v1/products")
                                .queryParam("ids", idList).queryParam("size", BATCH_SIZE).build())
                        .retrieve()
                        .body(CatalogPage.class);
                if (page == null || page.content() == null) {
                    throw new CatalogUnavailableException("Catalog sent an empty answer.", null);
                }
                page.content().forEach(p -> found.put(p.id(), p));
            } catch (RestClientException e) {
                throw new CatalogUnavailableException("Catalog could not be reached.", e);
            }
        }
        return found;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record CatalogPage(List<CatalogProduct> content) {

        CatalogPage {
            content = content == null ? null : new ArrayList<>(content);
        }
    }
}

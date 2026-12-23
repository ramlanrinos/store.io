package io.store.cart.catalog;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Where Catalog is and how long Cart waits for it. There is no default URL: the service refuses to start without
 * CATALOG_URL. Both timeouts are short on purpose, so a slow Catalog gives a quick 503 instead of a hanging request.
 */
@ConfigurationProperties(prefix = "catalog")
public record CatalogProperties(String url, Duration connectTimeout, Duration readTimeout) {

    public CatalogProperties {
        if (url == null || url.isBlank()) {
            throw new IllegalStateException("CATALOG_URL is not set (for example http://catalog-service:8080).");
        }
        connectTimeout = connectTimeout == null ? Duration.ofSeconds(2) : connectTimeout;
        readTimeout = readTimeout == null ? Duration.ofSeconds(3) : readTimeout;
    }
}

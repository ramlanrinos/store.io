package io.store.order.client;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Where Catalog is and how long Order waits for it. No default URL: the service refuses to start without CATALOG_URL. */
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

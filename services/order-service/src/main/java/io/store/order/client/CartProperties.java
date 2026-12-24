package io.store.order.client;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Where Cart is and how long Order waits for it. No default URL: the service refuses to start without CART_URL. */
@ConfigurationProperties(prefix = "cart")
public record CartProperties(String url, Duration connectTimeout, Duration readTimeout) {

    public CartProperties {
        if (url == null || url.isBlank()) {
            throw new IllegalStateException("CART_URL is not set (for example http://cart-service:8080).");
        }
        connectTimeout = connectTimeout == null ? Duration.ofSeconds(2) : connectTimeout;
        readTimeout = readTimeout == null ? Duration.ofSeconds(3) : readTimeout;
    }
}

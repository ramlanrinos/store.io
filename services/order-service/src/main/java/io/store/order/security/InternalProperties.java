package io.store.order.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The shared secret Order sends in the X-Internal-Key header when it calls Cart and Catalog (ADR-0008).
 * It comes from the environment (INTERNAL_API_KEY), never from Git. There is no default: the service refuses to start without a strong key.
 */
@ConfigurationProperties(prefix = "internal")
public record InternalProperties(String apiKey) {

    static final int MIN_LENGTH = 16;

    public InternalProperties {
        if (apiKey == null || apiKey.trim().length() < MIN_LENGTH) {
            throw new IllegalStateException(
                    "INTERNAL_API_KEY must be set to a secret of at least " + MIN_LENGTH + " characters.");
        }
    }
}

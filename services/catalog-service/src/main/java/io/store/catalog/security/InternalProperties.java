package io.store.catalog.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The shared secret other services send in the X-Internal-Key header (ADR-0008). It comes from the environment
 * (INTERNAL_API_KEY), never from Git. There is no default: the service refuses to start without a strong key.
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

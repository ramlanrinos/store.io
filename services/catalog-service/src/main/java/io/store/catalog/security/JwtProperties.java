package io.store.catalog.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * What Catalog needs to verify an access token (ADR-0005, ADR-0007). Only the PUBLIC key: Catalog can check
 * tokens but can never issue them. The key is the base64 text of an X.509 PEM public key on one line.
 */
@ConfigurationProperties(prefix = "jwt")
public record JwtProperties(String publicKey, String issuer) {
}

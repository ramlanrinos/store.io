package io.store.auth.config;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * JWT settings (ADR-0005). The keys are the base64 text of a PEM-encoded RSA key on one line:
 * the private key in PKCS#8 form, the public key in X.509 (SubjectPublicKeyInfo) form.
 */
@ConfigurationProperties(prefix = "jwt")
public record JwtProperties(String privateKey, String publicKey, String issuer, Duration accessTokenTtl) {
}

package io.store.catalog.security;

import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/** Loads Auth's public key and builds the decoder that verifies tokens. Fails fast on a bad key. */
@Configuration
@EnableConfigurationProperties(JwtProperties.class)
public class JwtDecoderConfig {

    private static final int MIN_KEY_BITS = 2048;

    @Bean
    public RSAPublicKey jwtPublicKey(JwtProperties properties) {
        try {
            RSAPublicKey key = (RSAPublicKey) KeyFactory.getInstance("RSA")
                    .generatePublic(new X509EncodedKeySpec(decode(properties.publicKey())));
            if (key.getModulus().bitLength() < MIN_KEY_BITS) {
                throw new IllegalStateException("JWT_PUBLIC_KEY must be an RSA key of at least " + MIN_KEY_BITS
                        + " bits.");
            }
            return key;
        } catch (GeneralSecurityException | ClassCastException e) {
            throw new IllegalStateException(
                    "JWT_PUBLIC_KEY is not a valid RSA public key (expected base64 of an X.509 PEM body).");
        }
    }

    /** Verifies signature (RS256 only), expiry and issuer, and requires an expiry to exist. */
    @Bean
    public JwtDecoder jwtDecoder(RSAPublicKey jwtPublicKey, JwtProperties properties) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(jwtPublicKey)
                .signatureAlgorithm(SignatureAlgorithm.RS256)
                .build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(properties.issuer()), requireExpiry()));
        return decoder;
    }

    /** A token without "exp" would never expire. Auth always sets it, so a token without one is not ours. */
    private static OAuth2TokenValidator<Jwt> requireExpiry() {
        OAuth2Error error = new OAuth2Error("invalid_token", "The token has no expiry", null);
        return jwt -> jwt.getExpiresAt() == null
                ? OAuth2TokenValidatorResult.failure(error)
                : OAuth2TokenValidatorResult.success();
    }

    private static byte[] decode(String base64) {
        if (base64 == null || base64.isBlank()) {
            throw new IllegalStateException("JWT_PUBLIC_KEY is not set. See services/catalog-service/README.md.");
        }
        try {
            // The value is the base64 of the PEM text; the PEM body is base64 again.
            String pem = new String(Base64.getDecoder().decode(base64.trim()));
            String body = pem.replaceAll("-----[A-Z ]+-----", "").replaceAll("\\s", "");
            return Base64.getDecoder().decode(body);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("JWT_PUBLIC_KEY is not valid base64 of a PEM key.");
        }
    }
}

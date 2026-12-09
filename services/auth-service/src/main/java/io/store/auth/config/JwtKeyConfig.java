package io.store.auth.config;

import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.time.Clock;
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
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;

/** Loads the RSA key pair and builds the JWT encoder (signing) and decoder (verifying). Fails fast on bad keys. */
@Configuration
@EnableConfigurationProperties({ JwtProperties.class, AdminProperties.class })
public class JwtKeyConfig {

    private static final int MIN_KEY_BITS = 2048;

    private final JwtProperties properties;

    public JwtKeyConfig(JwtProperties properties) {
        this.properties = properties;
    }

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    public RSAPrivateKey jwtPrivateKey() {
        try {
            RSAPrivateKey key = (RSAPrivateKey) KeyFactory.getInstance("RSA")
                    .generatePrivate(new PKCS8EncodedKeySpec(decode("JWT_PRIVATE_KEY", properties.privateKey())));
            requireStrong("JWT_PRIVATE_KEY", key.getModulus().bitLength());
            return key;
        } catch (GeneralSecurityException | ClassCastException e) {
            throw new IllegalStateException(
                    "JWT_PRIVATE_KEY is not a valid RSA private key (expected base64 of a PKCS#8 PEM body).");
        }
    }

    @Bean
    public RSAPublicKey jwtPublicKey() {
        try {
            RSAPublicKey key = (RSAPublicKey) KeyFactory.getInstance("RSA")
                    .generatePublic(new X509EncodedKeySpec(decode("JWT_PUBLIC_KEY", properties.publicKey())));
            requireStrong("JWT_PUBLIC_KEY", key.getModulus().bitLength());
            return key;
        } catch (GeneralSecurityException | ClassCastException e) {
            throw new IllegalStateException(
                    "JWT_PUBLIC_KEY is not a valid RSA public key (expected base64 of an X.509 PEM body).");
        }
    }

    @Bean
    public JwtEncoder jwtEncoder(RSAPrivateKey jwtPrivateKey, RSAPublicKey jwtPublicKey) {
        RSAKey jwk = new RSAKey.Builder(jwtPublicKey).privateKey(jwtPrivateKey).build();
        return new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(jwk)));
    }

    /**
     * Verifies signature (RS256 only), expiry and issuer, and requires an expiry to exist.
     * Used by the resource server (see SecurityConfig).
     */
    @Bean
    public JwtDecoder jwtDecoder(RSAPublicKey jwtPublicKey) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(jwtPublicKey)
                .signatureAlgorithm(SignatureAlgorithm.RS256)
                .build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(properties.issuer()), requireExpiry()));
        return decoder;
    }

    /**
     * The default timestamp check only rejects an "exp" that is in the past; a token with no "exp" at all would
     * pass and never expire. We always set "exp", so a token without one is not ours and is refused.
     */
    private static OAuth2TokenValidator<Jwt> requireExpiry() {
        OAuth2Error error = new OAuth2Error("invalid_token", "The token has no expiry", null);
        return jwt -> jwt.getExpiresAt() == null
                ? OAuth2TokenValidatorResult.failure(error)
                : OAuth2TokenValidatorResult.success();
    }

    private static byte[] decode(String name, String base64) {
        if (base64 == null || base64.isBlank()) {
            throw new IllegalStateException(name + " is not set. See services/auth-service/README.md to generate keys.");
        }
        try {
            // The value is the base64 of the PEM text; the PEM body is base64 again.
            String pem = new String(Base64.getDecoder().decode(base64.trim()));
            String body = pem.replaceAll("-----[A-Z ]+-----", "").replaceAll("\\s", "");
            return Base64.getDecoder().decode(body);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException(name + " is not valid base64 of a PEM key.");
        }
    }

    private static void requireStrong(String name, int bits) {
        if (bits < MIN_KEY_BITS) {
            throw new IllegalStateException(name + " must be an RSA key of at least " + MIN_KEY_BITS + " bits.");
        }
    }
}

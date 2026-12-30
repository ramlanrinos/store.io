package io.store.payment;

import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.UUID;

import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;

/** Signs valid access tokens with the throwaway test key, the way Auth would. */
public final class TestTokens {

    private TestTokens() {
    }

    /** A valid Authorization header value for this role and this user id (the token's subject). */
    public static String bearer(String role, UUID userId) {
        return bearer(role, userId.toString(), "store.io-auth", Instant.now().plusSeconds(300));
    }

    /** Full control, for the negative tests: subject, issuer and expiry (null leaves "exp" out). */
    public static String bearer(String role, String subject, String issuer, Instant expiresAt) {
        RSAKey jwk = new RSAKey.Builder((RSAPublicKey) TestJwtKeys.PAIR.getPublic())
                .privateKey((RSAPrivateKey) TestJwtKeys.PAIR.getPrivate()).build();
        NimbusJwtEncoder encoder = new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(jwk)));
        Instant now = Instant.now();
        // An already expired token must still be "issued before it expired", or the encoder refuses to build it.
        Instant issuedAt = expiresAt != null && expiresAt.isBefore(now) ? expiresAt.minusSeconds(60)
                : now.minusSeconds(1);
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
                .issuer(issuer)
                .subject(subject)
                .issuedAt(issuedAt)
                .id(UUID.randomUUID().toString());
        if (role != null) {
            claims.claim("role", role);
        }
        if (expiresAt != null) {
            claims.expiresAt(expiresAt);
        }
        return "Bearer " + encoder.encode(JwtEncoderParameters.from(
                JwsHeader.with(SignatureAlgorithm.RS256).build(), claims.build())).getTokenValue();
    }
}

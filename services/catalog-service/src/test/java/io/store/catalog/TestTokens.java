package io.store.catalog;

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

    /** The value for an Authorization header, for example {@code bearer("ADMIN")}. */
    public static String bearer(String role) {
        return bearer(role, UUID.randomUUID());
    }

    /** The same, for a known user id (the token subject, a UUID like the ones Auth issues). */
    public static String bearer(String role, UUID userId) {
        RSAKey jwk = new RSAKey.Builder((RSAPublicKey) TestJwtKeys.PAIR.getPublic())
                .privateKey((RSAPrivateKey) TestJwtKeys.PAIR.getPrivate()).build();
        NimbusJwtEncoder encoder = new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(jwk)));
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer("store.io-auth")
                .subject(userId.toString())
                .claim("role", role)
                .issuedAt(now.minusSeconds(1))
                .expiresAt(now.plusSeconds(300))
                .id(UUID.randomUUID().toString())
                .build();
        return "Bearer " + encoder.encode(JwtEncoderParameters.from(
                JwsHeader.with(SignatureAlgorithm.RS256).build(), claims)).getTokenValue();
    }
}

package io.store.auth.token;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.KeyPair;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Base64;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;

import io.store.auth.TestJwtKeys;
import io.store.auth.config.JwtKeyConfig;
import io.store.auth.config.JwtProperties;
import io.store.auth.user.Role;
import io.store.auth.user.User;

class TokenServiceTest {

    private static final Duration TTL = Duration.ofMinutes(15);

    private final KeyPair pair = TestJwtKeys.newKeyPair();
    private JwtProperties properties;
    private JwtKeyConfig config;
    private JwtDecoder decoder;
    private Instant now;
    private User user;

    @BeforeEach
    void setUp() {
        properties = new JwtProperties(TestJwtKeys.privateKeyValue(pair), TestJwtKeys.publicKeyValue(pair),
                "store.io-auth", TTL);
        config = new JwtKeyConfig(properties);
        decoder = config.jwtDecoder(config.jwtPublicKey());
        now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        user = new User("alice@example.com", "$2a$10$hashhashhashhashhashhashhashhashhashhashhashhashhash", Role.CUSTOMER);
    }

    private TokenService serviceAt(Instant instant) {
        RSAPrivateKey privateKey = config.jwtPrivateKey();
        RSAPublicKey publicKey = config.jwtPublicKey();
        return new TokenService(config.jwtEncoder(privateKey, publicKey), properties,
                Clock.fixed(instant, ZoneOffset.UTC));
    }

    @Test
    void issuesAnRs256TokenWithTheExpectedClaims() {
        AccessToken token = serviceAt(now).issueAccessToken(user);

        Jwt jwt = decoder.decode(token.value());
        assertThat(jwt.getHeaders().get("alg")).isEqualTo("RS256");
        assertThat(jwt.getSubject()).isEqualTo(user.getId().toString());
        assertThat(jwt.getClaimAsString("role")).isEqualTo("CUSTOMER");
        assertThat(jwt.getClaimAsString("iss")).isEqualTo("store.io-auth");
        assertThat(jwt.getIssuedAt()).isEqualTo(now);
        assertThat(jwt.getExpiresAt()).isEqualTo(now.plus(TTL));
        assertThat(jwt.getId()).isNotBlank();
        assertThat(token.expiresInSeconds()).isEqualTo(900);
    }

    @Test
    void tokenHoldsNoEmailOrPasswordHash() {
        String token = serviceAt(now).issueAccessToken(user).value();
        String payload = new String(Base64.getUrlDecoder().decode(token.split("\\.")[1]));

        assertThat(payload).doesNotContain("alice").doesNotContain("example.com").doesNotContain("$2a$");
    }

    @Test
    void eachTokenHasItsOwnId() {
        TokenService service = serviceAt(now);

        Jwt first = decoder.decode(service.issueAccessToken(user).value());
        Jwt second = decoder.decode(service.issueAccessToken(user).value());

        assertThat(first.getId()).isNotEqualTo(second.getId());
    }

    @Test
    void refusesATokenSignedByAnotherKey() {
        KeyPair other = TestJwtKeys.newKeyPair();
        JwtProperties otherProps = new JwtProperties(TestJwtKeys.privateKeyValue(other),
                TestJwtKeys.publicKeyValue(other), "store.io-auth", TTL);
        JwtKeyConfig otherConfig = new JwtKeyConfig(otherProps);
        String forged = new TokenService(
                otherConfig.jwtEncoder(otherConfig.jwtPrivateKey(), otherConfig.jwtPublicKey()),
                otherProps, Clock.fixed(now, ZoneOffset.UTC)).issueAccessToken(user).value();

        assertThatThrownBy(() -> decoder.decode(forged)).isInstanceOf(BadJwtException.class);
    }

    @Test
    void refusesATamperedToken() {
        String[] parts = serviceAt(now).issueAccessToken(user).value().split("\\.");
        String adminPayload = Base64.getUrlEncoder().withoutPadding().encodeToString(
                new String(Base64.getUrlDecoder().decode(parts[1])).replace("CUSTOMER", "ADMIN").getBytes());
        String tampered = parts[0] + "." + adminPayload + "." + parts[2];

        assertThatThrownBy(() -> decoder.decode(tampered)).isInstanceOf(BadJwtException.class);
    }

    @Test
    void refusesAnExpiredToken() {
        String old = serviceAt(now.minus(Duration.ofHours(1))).issueAccessToken(user).value();

        assertThatThrownBy(() -> decoder.decode(old)).isInstanceOf(BadJwtException.class);
    }

    @Test
    void refusesATokenFromAnotherIssuer() {
        JwtProperties otherIssuer = new JwtProperties(properties.privateKey(), properties.publicKey(),
                "someone-else", TTL);
        String token = new TokenService(config.jwtEncoder(config.jwtPrivateKey(), config.jwtPublicKey()),
                otherIssuer, Clock.fixed(now, ZoneOffset.UTC)).issueAccessToken(user).value();

        assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(BadJwtException.class);
    }
}

package io.store.order.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.jwk.source.ImmutableSecret;

import io.store.order.TestJwtKeys;
import io.store.order.TestTokens;

/**
 * Order verifies the access token itself (ADR-0005): bad tokens are 401, a valid token with the wrong role is 403.
 * The order history of a new customer is empty, so no other service is needed to see the answer.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class OrderJwtGuardIntegrationTest {

    private static final String ORDERS = "/api/v1/orders";
    private static final String ISSUER = "store.io-auth";
    private static final String SUBJECT = "3f0c1c52-8a5b-4d7e-9a43-0b1d2c3e4f50";

    @Container
    @ServiceConnection
    static MySQLContainer mysql = new MySQLContainer("mysql:8.4");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
        registry.add("cart.url", () -> "http://localhost:1");
        registry.add("catalog.url", () -> "http://localhost:1");
    }

    @Autowired
    private MockMvc mockMvc;

    @Test
    void validCustomerTokenIsAllowed() throws Exception {
        mockMvc.perform(get(ORDERS).header(HttpHeaders.AUTHORIZATION, TestTokens.bearer("CUSTOMER", UUID.randomUUID())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(0));
    }

    @Test
    void noTokenIs401ProblemJson() throws Exception {
        mockMvc.perform(get(ORDERS))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.status").value(401));
    }

    @Test
    void garbageTokenIs401() throws Exception {
        mockMvc.perform(get(ORDERS).header(HttpHeaders.AUTHORIZATION, "Bearer not-a-token"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void expiredTokenIs401() throws Exception {
        String expired = TestTokens.bearer("CUSTOMER", SUBJECT, ISSUER, Instant.now().minusSeconds(600));
        mockMvc.perform(get(ORDERS).header(HttpHeaders.AUTHORIZATION, expired)).andExpect(status().isUnauthorized());
    }

    @Test
    void tokenWithoutExpiryIs401() throws Exception {
        String neverExpires = TestTokens.bearer("CUSTOMER", SUBJECT, ISSUER, null);
        mockMvc.perform(get(ORDERS).header(HttpHeaders.AUTHORIZATION, neverExpires))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void tokenFromAnotherIssuerIs401() throws Exception {
        String other = TestTokens.bearer("CUSTOMER", SUBJECT, "someone-else", Instant.now().plusSeconds(300));
        mockMvc.perform(get(ORDERS).header(HttpHeaders.AUTHORIZATION, other)).andExpect(status().isUnauthorized());
    }

    @Test
    void tokenSignedWithAnotherKeyIs401() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair stranger = generator.generateKeyPair();
        RSAKey jwk = new RSAKey.Builder((RSAPublicKey) stranger.getPublic())
                .privateKey((RSAPrivateKey) stranger.getPrivate()).build();
        String token = new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(jwk))).encode(
                JwtEncoderParameters.from(JwsHeader.with(SignatureAlgorithm.RS256).build(), claims("CUSTOMER")))
                .getTokenValue();

        mockMvc.perform(get(ORDERS).header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isUnauthorized());
    }

    /** The classic attack: HS256 with the public key as the secret. Ours only accepts RS256. */
    @Test
    void hmacTokenSignedWithThePublicKeyIs401() throws Exception {
        NimbusJwtEncoder encoder = new NimbusJwtEncoder(
                new ImmutableSecret<>(TestJwtKeys.PAIR.getPublic().getEncoded()));
        String token = encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(),
                claims("CUSTOMER"))).getTokenValue();

        mockMvc.perform(get(ORDERS).header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void tokenWhoseSubjectIsNotAUserIdIs401() throws Exception {
        String odd = TestTokens.bearer("CUSTOMER", "not-a-number", ISSUER, Instant.now().plusSeconds(300));
        mockMvc.perform(get(ORDERS).header(HttpHeaders.AUTHORIZATION, odd)).andExpect(status().isUnauthorized());
    }

    @Test
    void adminIs403ProblemJson() throws Exception {
        mockMvc.perform(get(ORDERS).header(HttpHeaders.AUTHORIZATION, TestTokens.bearer("ADMIN", UUID.randomUUID())))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.status").value(403));
    }

    @Test
    void validTokenWithoutRoleIs403() throws Exception {
        String noRole = TestTokens.bearer(null, SUBJECT, ISSUER, Instant.now().plusSeconds(300));
        mockMvc.perform(get(ORDERS).header(HttpHeaders.AUTHORIZATION, noRole)).andExpect(status().isForbidden());
    }

    @Test
    void healthIsPublic() throws Exception {
        mockMvc.perform(get("/health")).andExpect(status().isOk());
    }

    @Test
    void unknownPathsNeedAToken() throws Exception {
        mockMvc.perform(get("/api/v1/anything-else")).andExpect(status().isUnauthorized());
    }

    private static JwtClaimsSet claims(String role) {
        Instant now = Instant.now();
        return JwtClaimsSet.builder().issuer(ISSUER).subject(SUBJECT).claim("role", role)
                .issuedAt(now.minusSeconds(1)).expiresAt(now.plusSeconds(300)).build();
    }
}

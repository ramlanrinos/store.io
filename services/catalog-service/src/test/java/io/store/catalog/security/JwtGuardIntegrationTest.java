package io.store.catalog.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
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
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.jwk.source.ImmutableSecret;

import io.store.catalog.TestJwtKeys;
import io.store.catalog.security.JwtGuardIntegrationTest.AdminPingController;

/**
 * The guard in front of Catalog: reads stay public, /api/v1/admin needs an ADMIN token, everything else needs
 * any valid token. Tokens are signed here with a throwaway key, the way Auth would sign them.
 * The admin routes arrive in #59, so a tiny test-only controller stands in for them.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
@Import(AdminPingController.class)
class JwtGuardIntegrationTest {

    private static final String ADMIN_PING = "/api/v1/admin/ping";
    private static final String ISSUER = "store.io-auth";

    @Container
    @ServiceConnection
    static MySQLContainer mysql = new MySQLContainer("mysql:8.4");

    @DynamicPropertySource
    static void keys(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
    }

    /** Stands in for the real admin endpoints (#59). Exists only in the test classpath. */
    @RestController
    static class AdminPingController {
        @GetMapping(ADMIN_PING)
        String ping() {
            return "pong";
        }
    }

    @Autowired
    private MockMvc mockMvc;

    // ---- public reads ----

    @Test
    void healthAndReadsNeedNoToken() throws Exception {
        mockMvc.perform(get("/health")).andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/categories")).andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/products")).andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/products/1")).andExpect(status().isOk());
    }

    @Test
    void onlyReadsArePublic() throws Exception {
        // Same path as a public read, but a write method: it is not on the public list.
        mockMvc.perform(post("/api/v1/products").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void unknownPathsAreDeniedByDefault() throws Exception {
        mockMvc.perform(get("/api/v1/anything-else")).andExpect(status().isUnauthorized());
    }

    // ---- admin: who gets 401 ----

    @Test
    void adminWithoutTokenIs401ProblemJson() throws Exception {
        mockMvc.perform(get(ADMIN_PING))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(401));
    }

    @Test
    void garbageTokenIs401() throws Exception {
        mockMvc.perform(get(ADMIN_PING).header(HttpHeaders.AUTHORIZATION, "Bearer not-a-jwt"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void tokenSignedWithAnotherKeyIs401() throws Exception {
        String forged = rsaToken(newKeyPair(), ISSUER, "ADMIN", Instant.now().plusSeconds(300));
        mockMvc.perform(get(ADMIN_PING).header(HttpHeaders.AUTHORIZATION, "Bearer " + forged))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void expiredTokenIs401() throws Exception {
        String expired = rsaToken(TestJwtKeys.PAIR, ISSUER, "ADMIN", Instant.now().minusSeconds(600));
        mockMvc.perform(get(ADMIN_PING).header(HttpHeaders.AUTHORIZATION, "Bearer " + expired))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void tokenWithoutExpiryIs401() throws Exception {
        String neverExpires = rsaToken(TestJwtKeys.PAIR, ISSUER, "ADMIN", null);
        mockMvc.perform(get(ADMIN_PING).header(HttpHeaders.AUTHORIZATION, "Bearer " + neverExpires))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void tokenFromAnotherIssuerIs401() throws Exception {
        String other = rsaToken(TestJwtKeys.PAIR, "someone-else", "ADMIN", Instant.now().plusSeconds(300));
        mockMvc.perform(get(ADMIN_PING).header(HttpHeaders.AUTHORIZATION, "Bearer " + other))
                .andExpect(status().isUnauthorized());
    }

    /**
     * The classic attack: sign with HS256 using the public key as the shared secret. A decoder that trusts the
     * token's own "alg" header would accept it. Ours only accepts RS256.
     */
    @Test
    void hmacTokenSignedWithThePublicKeyIs401() throws Exception {
        byte[] publicKeyBytes = TestJwtKeys.PAIR.getPublic().getEncoded();
        NimbusJwtEncoder encoder = new NimbusJwtEncoder(new ImmutableSecret<>(publicKeyBytes));
        JwtClaimsSet claims = claims(ISSUER, "ADMIN", Instant.now().plusSeconds(300));
        String token = encoder.encode(JwtEncoderParameters.from(
                JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
        mockMvc.perform(get(ADMIN_PING).header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isUnauthorized());
    }

    // ---- admin: 403 and 200 ----

    @Test
    void customerIs403ProblemJson() throws Exception {
        mockMvc.perform(get(ADMIN_PING).header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("CUSTOMER")))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(403));
    }

    @Test
    void validTokenWithoutRoleIs403() throws Exception {
        mockMvc.perform(get(ADMIN_PING).header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken(null)))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminIsAllowed() throws Exception {
        mockMvc.perform(get(ADMIN_PING).header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(content().string("pong"));
    }

    // ---- helpers ----

    private static String validToken(String role) {
        return rsaToken(TestJwtKeys.PAIR, ISSUER, role, Instant.now().plusSeconds(300));
    }

    /** Signs a token with RS256 like Auth does. A null expiry leaves "exp" out. */
    private static String rsaToken(KeyPair pair, String issuer, String role, Instant expiresAt) {
        RSAKey jwk = new RSAKey.Builder((RSAPublicKey) pair.getPublic())
                .privateKey((RSAPrivateKey) pair.getPrivate()).build();
        NimbusJwtEncoder encoder = new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(jwk)));
        return encoder.encode(JwtEncoderParameters.from(
                JwsHeader.with(SignatureAlgorithm.RS256).build(), claims(issuer, role, expiresAt))).getTokenValue();
    }

    private static JwtClaimsSet claims(String issuer, String role, Instant expiresAt) {
        // The encoder refuses an expiry before the issue time, so an expired token is issued even earlier.
        Instant issuedAt = expiresAt != null && expiresAt.isBefore(Instant.now())
                ? expiresAt.minusSeconds(600)
                : Instant.now().minusSeconds(1);
        JwtClaimsSet.Builder builder = JwtClaimsSet.builder()
                .issuer(issuer)
                .subject("42")
                .issuedAt(issuedAt)
                .id(UUID.randomUUID().toString());
        if (role != null) {
            builder.claim("role", role);
        }
        if (expiresAt != null) {
            builder.expiresAt(expiresAt);
        }
        return builder.build();
    }

    private static KeyPair newKeyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}

package io.store.auth.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

import io.store.auth.TestJwtKeys;
import io.store.auth.token.TokenService;
import io.store.auth.user.Role;
import io.store.auth.user.User;

/**
 * Things an attacker would try against the guard, on top of SecurityIntegrationTest: forged tokens, odd role
 * claims, path and method tricks, CORS, response headers, injection input and secrets in logs.
 * The rule for the path and method tricks: without admin rights the answer is never a 2xx.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
class AttackSurfaceIntegrationTest {

    @Container
    @ServiceConnection
    static MySQLContainer mysql = new MySQLContainer("mysql:8.4");

    @DynamicPropertySource
    static void keys(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
    }

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TokenService tokenService;

    @Autowired
    RSAPrivateKey appPrivateKey;

    @Autowired
    RSAPublicKey appPublicKey;

    private final User customer = new User("customer@example.com", "hash", Role.CUSTOMER);
    private final User admin = new User("admin@example.com", "hash", Role.ADMIN);

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM users");
    }

    // ---- helpers ----

    /** A claim set that would pass every check (right issuer, not expired) unless a test changes something. */
    private JWTClaimsSet.Builder validClaims() {
        Instant now = Instant.now();
        return new JWTClaimsSet.Builder()
                .issuer("store.io-auth")
                .subject(UUID.randomUUID().toString())
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(600)))
                .claim("role", "CUSTOMER");
    }

    private String signRs256(JWTClaimsSet claims) throws Exception {
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims);
        jwt.sign(new RSASSASigner(appPrivateKey)); // the real private key: only the claims are suspicious
        return jwt.serialize();
    }

    private MvcResult call(MockHttpServletRequestBuilder request, String bearer) throws Exception {
        if (bearer != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + bearer);
        }
        return mockMvc.perform(request).andReturn();
    }

    /**
     * Status of a request, where a request the firewall refuses outright (it throws) counts as 400.
     * Either way the request did not get through, which is all these tests need.
     */
    private int statusOf(MockHttpServletRequestBuilder request, String bearer) {
        try {
            return call(request, bearer).getResponse().getStatus();
        } catch (Exception rejected) {
            return 400;
        }
    }

    private String customerToken() {
        return tokenService.issueAccessToken(customer).value();
    }

    // ---- token attacks ----

    @Test
    void aTokenSignedWithHs256UsingThePublicKeyAsSecretGets401() throws Exception {
        // Algorithm confusion: the public key is public, so if a server accepted HS256 it could be used as the
        // HMAC secret and anyone could mint admin tokens. Our decoder only accepts RS256.
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), validClaims().claim("role", "ADMIN").build());
        jwt.sign(new MACSigner(appPublicKey.getEncoded()));

        assertThat(call(get("/api/v1/admin/ping"), jwt.serialize()).getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void aTokenThatIsNotValidYetGets401() throws Exception {
        String token = signRs256(validClaims()
                .notBeforeTime(Date.from(Instant.now().plusSeconds(3600))).build());

        assertThat(call(get("/api/v1/auth/me"), token).getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void aTokenWithoutAnExpiryGets401() throws Exception {
        // A token that never expires must not be accepted, even with a valid signature.
        String token = signRs256(validClaims().expirationTime(null).build());

        assertThat(call(get("/api/v1/auth/me"), token).getResponse().getStatus()).isEqualTo(401);
    }

    // ---- role claim abuse ----

    @ParameterizedTest
    @ValueSource(strings = { "admin", "Admin", "SUPERUSER", "ADMIN ", " ADMIN", "ROLE_ADMIN", "", "ADMIN,CUSTOMER" })
    void oddRoleValuesNeverGetAdminAccess(String role) throws Exception {
        String token = signRs256(validClaims().claim("role", role).build());

        assertThat(call(get("/api/v1/admin/ping"), token).getResponse().getStatus()).isEqualTo(403);
    }

    @Test
    void aRoleSentAsAListIsNotAnAdmin() throws Exception {
        String token = signRs256(validClaims().claim("role", List.of("ADMIN")).build());

        assertThat(call(get("/api/v1/admin/ping"), token).getResponse().getStatus()).isEqualTo(403);
    }

    @Test
    void aRoleSentAsANumberOrObjectIsNotAnAdmin() throws Exception {
        assertThat(call(get("/api/v1/admin/ping"), signRs256(validClaims().claim("role", 1).build()))
                .getResponse().getStatus()).isEqualTo(403);
        assertThat(call(get("/api/v1/admin/ping"),
                signRs256(validClaims().claim("role", java.util.Map.of("name", "ADMIN")).build()))
                .getResponse().getStatus()).isEqualTo(403);
    }

    // ---- path tricks ----

    @ParameterizedTest
    @ValueSource(strings = {
            "/api/v1/admin/ping/",
            "//api/v1/admin/ping",
            "/api/v1/admin/ping;jsessionid=x",
            "/api/v1/admin/ping%2f",
            "/api/v1/admin/%2e%2e/admin/ping",
            "/api/v1/auth/../admin/ping",
            "/API/V1/ADMIN/PING",
            "/api/v1/admin/ping.json",
            "/api/v1/admin//ping" })
    void adminPathVariantsNeverLetAnUnauthorisedCallerThrough(String path) throws Exception {
        assertThat(statusOf(get(path), null)).isBetween(400, 499);
        assertThat(statusOf(get(path), customerToken())).isBetween(400, 499);
    }

    // ---- methods ----

    @ParameterizedTest
    @ValueSource(strings = { "PUT", "PATCH", "DELETE" })
    void unexpectedMethodsOnPublicAuthPathsAreNotAccepted(String method) {
        MockHttpServletRequestBuilder request = switch (method) {
            case "PUT" -> put("/api/v1/auth/login");
            case "PATCH" -> patch("/api/v1/auth/login");
            default -> delete("/api/v1/auth/login");
        };
        assertThat(statusOf(request.contentType(MediaType.APPLICATION_JSON).content("{}"), null))
                .isBetween(400, 499);
    }

    @Test
    void headAndOptionsOnAdminNeedAToken() throws Exception {
        assertThat(call(head("/api/v1/admin/ping"), null).getResponse().getStatus()).isEqualTo(401);
        assertThat(call(options("/api/v1/admin/ping"), null).getResponse().getStatus()).isEqualTo(401);
    }

    // ---- CORS ----

    @Test
    void aBrowserPreflightFromAnotherOriginGetsNoCorsHeaders() throws Exception {
        // The service is not browser-facing (the BFF is), so it must not invite cross-origin calls.
        MvcResult result = call(options("/api/v1/auth/login")
                .header(HttpHeaders.ORIGIN, "http://evil.example")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST"), null);

        assertThat(result.getResponse().getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN)).isNull();
        assertThat(result.getResponse().getStatus()).isBetween(400, 499);
    }

    @Test
    void aCrossOriginRequestGetsNoCorsHeaders() throws Exception {
        MvcResult result = call(post("/api/v1/auth/login").header(HttpHeaders.ORIGIN, "http://evil.example")
                .contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"a@b.co\",\"password\":\"x\"}"), null);

        assertThat(result.getResponse().getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN)).isNull();
    }

    // ---- response hygiene ----

    @Test
    void tokenResponsesAreNeverCached() throws Exception {
        call(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"alice@example.com\",\"password\":\"secret123\"}"), null);
        MvcResult login = call(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"alice@example.com\",\"password\":\"secret123\"}"), null);

        assertThat(login.getResponse().getStatus()).isEqualTo(200);
        assertThat(login.getResponse().getHeader(HttpHeaders.CACHE_CONTROL)).contains("no-store");
        assertThat(login.getResponse().getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
    }

    @Test
    void errorResponsesLeakNoInternals() throws Exception {
        MvcResult bad = call(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content("{bad"), null);

        assertThat(bad.getResponse().getStatus()).isEqualTo(400);
        assertThat(bad.getResponse().getContentAsString())
                .doesNotContain("Exception", "io.store", "org.springframework", "\tat ", "jackson");
    }

    // ---- injection input ----

    @ParameterizedTest
    @ValueSource(strings = { "' OR '1'='1", "admin@example.com' --", "x'; DROP TABLE users; --", "\" OR \"\"=\"" })
    void sqlMetacharactersInTheEmailNeverCauseAServerErrorOrALogin(String email) throws Exception {
        String body = "{\"email\":\"" + email.replace("\"", "\\\"") + "\",\"password\":\"whatever123\"}";

        assertThat(call(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content(body), null)
                .getResponse().getStatus()).isEqualTo(401);
        assertThat(call(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON).content(body), null)
                .getResponse().getStatus()).isEqualTo(400);
        // The users table is still there.
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM users", Integer.class)).isZero();
    }

    // ---- secrets in logs ----

    @Test
    void passwordsNeverAppearInTheLogs(CapturedOutput output) throws Exception {
        String canary = "Zq9-leak-canary";
        call(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"alice@example.com\",\"password\":\"" + canary + "\"}"), null);
        call(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"alice@example.com\",\"password\":\"Wrong-" + canary + "\"}"), null);
        call(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"bob@example.com\",\"password\":\"Cn4ry\"}"), null); // too short, rejected

        assertThat(output.getAll()).doesNotContain(canary, "Cn4ry");
    }
}

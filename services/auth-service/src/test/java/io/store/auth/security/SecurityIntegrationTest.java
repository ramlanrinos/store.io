package io.store.auth.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import io.store.auth.TestJwtKeys;
import io.store.auth.config.JwtKeyConfig;
import io.store.auth.config.JwtProperties;
import io.store.auth.token.TokenService;
import io.store.auth.user.Role;
import io.store.auth.user.User;
import tools.jackson.databind.json.JsonMapper;

/** The guard in front of the whole API: who gets 401, who gets 403, and what stays public. */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class SecurityIntegrationTest {

    @Container
    @ServiceConnection
    static MySQLContainer mysql = new MySQLContainer("mysql:8.4");

    @DynamicPropertySource
    static void keys(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TokenService tokenService; // signs with the application's real key

    @Autowired
    private RSAPrivateKey appPrivateKey;

    @Autowired
    private RSAPublicKey appPublicKey;

    private final JsonMapper json = JsonMapper.builder().build();

    private final User customer = new User("customer@example.com", "hash", Role.CUSTOMER);
    private final User admin = new User("admin@example.com", "hash", Role.ADMIN);

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM users");
    }

    private String customerToken() {
        return tokenService.issueAccessToken(customer).value();
    }

    private String adminToken() {
        return tokenService.issueAccessToken(admin).value();
    }

    /** Mints a token like the real service does, but with a chosen key, issuer and clock. */
    private String mint(User user, RSAPrivateKey priv, RSAPublicKey pub, String issuer, Clock clock) {
        JwtProperties props = new JwtProperties(null, null, issuer, Duration.ofMinutes(15));
        var encoder = new JwtKeyConfig(props).jwtEncoder(priv, pub);
        return new TokenService(encoder, props, clock).issueAccessToken(user).value();
    }

    private ResultActions call(MockHttpServletRequestBuilder request, String bearer) throws Exception {
        if (bearer != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + bearer);
        }
        return mockMvc.perform(request);
    }

    private void assertUnauthorized(ResultActions result) throws Exception {
        result.andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
                .andExpect(jsonPath("$.status").value(401));
    }

    // ---- 401: no usable token ----

    @Test
    void noTokenGets401AsProblemJson() throws Exception {
        assertUnauthorized(call(get("/api/v1/auth/me"), null));
        assertUnauthorized(call(get("/api/v1/admin/ping"), null));
    }

    @Test
    void garbageTokenGets401() throws Exception {
        assertUnauthorized(call(get("/api/v1/auth/me"), "not-a-jwt"));
    }

    @Test
    void expiredTokenGets401() throws Exception {
        Clock longAgo = Clock.fixed(Instant.now().minus(Duration.ofHours(2)), ZoneOffset.UTC);
        String expired = mint(customer, appPrivateKey, appPublicKey, "store.io-auth", longAgo);

        assertUnauthorized(call(get("/api/v1/auth/me"), expired));
    }

    @Test
    void tokenSignedWithAnotherKeyGets401() throws Exception {
        KeyPair other = TestJwtKeys.newKeyPair();
        String forged = mint(admin, (RSAPrivateKey) other.getPrivate(), (RSAPublicKey) other.getPublic(),
                "store.io-auth", Clock.systemUTC());

        assertUnauthorized(call(get("/api/v1/admin/ping"), forged));
    }

    @Test
    void tokenFromAnotherIssuerGets401() throws Exception {
        String foreign = mint(admin, appPrivateKey, appPublicKey, "someone-else", Clock.systemUTC());

        assertUnauthorized(call(get("/api/v1/admin/ping"), foreign));
    }

    @Test
    void unsignedTokenWithAlgNoneGets401() throws Exception {
        Base64.Encoder b64 = Base64.getUrlEncoder().withoutPadding();
        String header = b64.encodeToString("{\"alg\":\"none\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        String claims = b64.encodeToString((
                "{\"iss\":\"store.io-auth\",\"sub\":\"" + admin.getId() + "\",\"role\":\"ADMIN\",\"exp\":"
                        + (Instant.now().getEpochSecond() + 600) + "}").getBytes(StandardCharsets.UTF_8));

        assertUnauthorized(call(get("/api/v1/admin/ping"), header + "." + claims + "."));
    }

    @Test
    void aRefreshTokenIsNotAnAccessToken() throws Exception {
        mockMvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"alice@example.com\",\"password\":\"secret123\"}")).andExpect(status().isCreated());
        String body = mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"alice@example.com\",\"password\":\"secret123\"}"))
                .andReturn().getResponse().getContentAsString();
        String refresh = json.readTree(body).get("refreshToken").asString();

        assertUnauthorized(call(get("/api/v1/auth/me"), refresh));
    }

    // ---- 403: valid token, wrong role ----

    @Test
    void customerOnAnAdminEndpointGets403() throws Exception {
        call(get("/api/v1/admin/ping"), customerToken())
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(403));
    }

    @Test
    void aTokenWithoutARoleClaimGets403OnAdminEndpoints() throws Exception {
        // Valid signature and issuer, but no "role": it must not be treated as an admin.
        JwtProperties props = new JwtProperties(null, null, "store.io-auth", Duration.ofMinutes(15));
        var encoder = new JwtKeyConfig(props).jwtEncoder(appPrivateKey, appPublicKey);
        var claims = org.springframework.security.oauth2.jwt.JwtClaimsSet.builder()
                .issuer("store.io-auth").subject(admin.getId().toString())
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(600)).build();
        var header = org.springframework.security.oauth2.jwt.JwsHeader
                .with(org.springframework.security.oauth2.jose.jws.SignatureAlgorithm.RS256).build();
        String noRole = encoder.encode(
                org.springframework.security.oauth2.jwt.JwtEncoderParameters.from(header, claims)).getTokenValue();

        call(get("/api/v1/admin/ping"), noRole).andExpect(status().isForbidden());
    }

    // ---- 200: allowed ----

    @Test
    void adminOnAnAdminEndpointGets200() throws Exception {
        call(get("/api/v1/admin/ping"), adminToken())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ok"));
    }

    @Test
    void meReturnsTheIdAndRoleFromTheToken() throws Exception {
        call(get("/api/v1/auth/me"), customerToken())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(customer.getId().toString()))
                .andExpect(jsonPath("$.role").value("CUSTOMER"));
        call(get("/api/v1/auth/me"), adminToken())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(admin.getId().toString()))
                .andExpect(jsonPath("$.role").value("ADMIN"));
    }

    // ---- still public ----

    @Test
    void healthRegisterLoginRefreshAndLogoutNeedNoToken() throws Exception {
        call(get("/health"), null).andExpect(status().isOk());
        call(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"bob@example.com\",\"password\":\"secret123\"}"), null)
                .andExpect(status().isCreated());
        call(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"bob@example.com\",\"password\":\"wrong-pass1\"}"), null)
                .andExpect(status().isUnauthorized()); // 401 from the service itself (bad credentials), not the guard
        call(post("/api/v1/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                .content("{\"refreshToken\":\"unknown\"}"), null).andExpect(status().isUnauthorized());
        call(post("/api/v1/auth/logout").contentType(MediaType.APPLICATION_JSON)
                .content("{\"refreshToken\":\"unknown\"}"), null).andExpect(status().isNoContent());
    }

    @Test
    void unknownPathsStayClosedWithoutAToken() throws Exception {
        assertUnauthorized(call(get("/api/v1/does-not-exist"), null));
    }
}

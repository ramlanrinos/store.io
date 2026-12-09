package io.store.auth.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import io.store.auth.TestJwtKeys;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class RefreshIntegrationTest {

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

    private final JsonMapper json = JsonMapper.builder().build();

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM users"); // refresh_tokens rows go with it (ON DELETE CASCADE)
    }

    private ResultActions postJson(String url, String body) throws Exception {
        return mockMvc.perform(post(url).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private String loginAndGetRefreshToken(String email) throws Exception {
        postJson("/api/v1/auth/register", "{\"email\":\"" + email + "\",\"password\":\"secret123\"}")
                .andExpect(status().isCreated());
        String body = postJson("/api/v1/auth/login", "{\"email\":\"" + email + "\",\"password\":\"secret123\"}")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("refreshToken").asString();
    }

    private ResultActions refresh(String token) throws Exception {
        return postJson("/api/v1/auth/refresh", "{\"refreshToken\":\"" + token + "\"}");
    }

    private ResultActions logout(String token) throws Exception {
        return postJson("/api/v1/auth/logout", "{\"refreshToken\":\"" + token + "\"}");
    }

    @Test
    void loginReturnsAnOpaqueRefreshToken() throws Exception {
        String token = loginAndGetRefreshToken("alice@example.com");

        assertThat(token).hasSize(43).matches("[A-Za-z0-9_-]+");
    }

    @Test
    void databaseStoresOnlyTheHashOfTheToken() throws Exception {
        String token = loginAndGetRefreshToken("alice@example.com");

        List<Map<String, Object>> rows = jdbc.queryForList("SELECT token_hash FROM refresh_tokens");
        assertThat(rows).hasSize(1);
        String stored = (String) rows.get(0).get("token_hash");
        assertThat(stored).hasSize(64).isNotEqualTo(token);
        assertThat(stored).isEqualTo(sha256Hex(token));
    }

    @Test
    void refreshGivesNewAccessAndRefreshTokens() throws Exception {
        String old = loginAndGetRefreshToken("alice@example.com");

        String body = refresh(old).andExpect(status().isOk())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresIn").value(900))
                .andReturn().getResponse().getContentAsString();

        assertThat(json.readTree(body).get("accessToken").asString().split("\\.")).hasSize(3);
        assertThat(json.readTree(body).get("refreshToken").asString()).isNotEqualTo(old);
    }

    @Test
    void usedRefreshTokenCannotBeUsedAgain() throws Exception {
        String old = loginAndGetRefreshToken("alice@example.com");
        refresh(old).andExpect(status().isOk());

        refresh(old).andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    }

    @Test
    void reusingAUsedTokenRevokesTheNewerTokenToo() throws Exception {
        String first = loginAndGetRefreshToken("alice@example.com");
        String second = json.readTree(refresh(first).andReturn().getResponse().getContentAsString())
                .get("refreshToken").asString();

        refresh(first).andExpect(status().isUnauthorized()); // theft signal
        refresh(second).andExpect(status().isUnauthorized()); // whole family is dead now
    }

    @Test
    void reuseDoesNotAffectOtherUsers() throws Exception {
        String alice = loginAndGetRefreshToken("alice@example.com");
        String bob = loginAndGetRefreshToken("bob@example.com");
        refresh(alice).andExpect(status().isOk());
        refresh(alice).andExpect(status().isUnauthorized());

        refresh(bob).andExpect(status().isOk());
    }

    @Test
    void expiredRefreshTokenIsRejected() throws Exception {
        String token = loginAndGetRefreshToken("alice@example.com");
        // expires_at = created_at means "expired at creation"; no time-zone maths needed
        jdbc.update("UPDATE refresh_tokens SET expires_at = created_at");

        refresh(token).andExpect(status().isUnauthorized());
    }

    @Test
    void unknownRefreshTokenIsRejected() throws Exception {
        refresh("not-a-real-token").andExpect(status().isUnauthorized());
    }

    @Test
    void blankRefreshTokenIsABadRequest() throws Exception {
        postJson("/api/v1/auth/refresh", "{\"refreshToken\":\"\"}").andExpect(status().isBadRequest());
    }

    @Test
    void logoutRevokesTheToken() throws Exception {
        String token = loginAndGetRefreshToken("alice@example.com");

        logout(token).andExpect(status().isNoContent());

        refresh(token).andExpect(status().isUnauthorized());
    }

    @Test
    void logoutIsSafeToRepeatAndIgnoresUnknownTokens() throws Exception {
        String token = loginAndGetRefreshToken("alice@example.com");

        logout(token).andExpect(status().isNoContent());
        logout(token).andExpect(status().isNoContent());
        logout("not-a-real-token").andExpect(status().isNoContent());
    }

    @Test
    void eachLoginCreatesItsOwnIndependentToken() throws Exception {
        String first = loginAndGetRefreshToken("alice@example.com");
        String body = postJson("/api/v1/auth/login", "{\"email\":\"alice@example.com\",\"password\":\"secret123\"}")
                .andReturn().getResponse().getContentAsString();
        String second = json.readTree(body).get("refreshToken").asString();

        logout(first).andExpect(status().isNoContent());

        refresh(second).andExpect(status().isOk()); // another device stays logged in
    }

    private static String sha256Hex(String value) throws Exception {
        byte[] d = java.security.MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return java.util.HexFormat.of().formatHex(d);
    }
}

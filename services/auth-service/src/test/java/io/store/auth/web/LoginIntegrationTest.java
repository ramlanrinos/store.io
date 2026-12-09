package io.store.auth.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import io.store.auth.TestJwtKeys;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class LoginIntegrationTest {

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
    private JwtDecoder decoder;

    private final JsonMapper json = JsonMapper.builder().build();

    @BeforeEach
    void cleanUsers() {
        jdbc.update("DELETE FROM users");
    }

    private ResultActions postJson(String url, String body) throws Exception {
        return mockMvc.perform(post(url).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private String register(String email, String password) throws Exception {
        String body = postJson("/api/v1/auth/register", "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}")
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("id").asString();
    }

    private ResultActions login(String email, String password) throws Exception {
        return postJson("/api/v1/auth/login", "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}");
    }

    @Test
    void registeredUserGetsAVerifiableAccessToken() throws Exception {
        String id = register("alice@example.com", "secret123");

        String body = login("alice@example.com", "secret123")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresIn").value(900))
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andReturn().getResponse().getContentAsString();

        JsonNode node = json.readTree(body);
        Jwt jwt = decoder.decode(node.get("accessToken").asString());
        assertThat(jwt.getSubject()).isEqualTo(id);
        assertThat(jwt.getClaimAsString("role")).isEqualTo("CUSTOMER");
        assertThat(body).doesNotContain("$2a$").doesNotContain("secret123");
    }

    @Test
    void emailIsMatchedIgnoringCase() throws Exception {
        register("bob@example.com", "secret123");

        login("BOB@Example.com", "secret123").andExpect(status().isOk());
    }

    @Test
    void wrongPasswordAndUnknownEmailGiveTheSame401() throws Exception {
        register("carol@example.com", "secret123");

        String wrongPassword = login("carol@example.com", "wrong-pass1")
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andReturn().getResponse().getContentAsString();
        String unknownEmail = login("nobody@example.com", "secret123")
                .andExpect(status().isUnauthorized())
                .andReturn().getResponse().getContentAsString();

        assertThat(wrongPassword).isEqualTo(unknownEmail);
        assertThat(wrongPassword).doesNotContain("carol").doesNotContain("nobody");
    }

    @Test
    void blankFieldsGive400() throws Exception {
        postJson("/api/v1/auth/login", "{\"email\":\"\",\"password\":\"\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors").isNotEmpty());
        postJson("/api/v1/auth/login", "{}").andExpect(status().isBadRequest());
    }

    @Test
    void aPasswordLongerThan72CharactersGives400NotAServerError() throws Exception {
        login("alice@example.com", "x".repeat(80)).andExpect(status().isBadRequest());
    }

    @Test
    void aShortPasswordWithMoreThan72BytesIsJustWrong() throws Exception {
        // 40 characters but 120 bytes in UTF-8.
        login("alice@example.com", "é".repeat(30) + "a".repeat(10) + "é".repeat(30))
                .andExpect(status().isUnauthorized());
    }
}

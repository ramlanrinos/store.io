package io.store.auth.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

/** Whole stack against a real MySQL 8.4: HTTP, validation, service, JPA and the Flyway schema. */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class RegistrationIntegrationTest {

    private static final String URL = "/api/v1/auth/register";

    @Container
    @ServiceConnection
    static MySQLContainer mysql = new MySQLContainer("mysql:8.4");

    @DynamicPropertySource
    static void keys(DynamicPropertyRegistry registry) {
        io.store.auth.TestJwtKeys.register(registry);
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void cleanUsers() {
        jdbc.update("DELETE FROM users");
    }

    private org.springframework.test.web.servlet.ResultActions register(String json) throws Exception {
        return mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    @Test
    void registersACustomerAndNeverReturnsThePassword() throws Exception {
        register("{\"email\":\"alice@example.com\",\"password\":\"secret123\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.email").value("alice@example.com"))
                .andExpect(jsonPath("$.role").value("CUSTOMER"))
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("secret123"))));

        Map<String, Object> row = jdbc.queryForMap(
                "SELECT password_hash, role FROM users WHERE email = 'alice@example.com'");
        assertThat((String) row.get("password_hash")).startsWith("$2").isNotEqualTo("secret123");
        assertThat(row.get("role")).isEqualTo("CUSTOMER");
    }

    @Test
    void ignoresARoleSentByTheClient() throws Exception {
        register("{\"email\":\"mallory@example.com\",\"password\":\"secret123\",\"role\":\"ADMIN\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.role").value("CUSTOMER"));

        assertThat(jdbc.queryForObject("SELECT role FROM users WHERE email = 'mallory@example.com'", String.class))
                .isEqualTo("CUSTOMER");
    }

    @Test
    void rejectsTheSameEmailInAnotherCaseWith409() throws Exception {
        register("{\"email\":\"bob@example.com\",\"password\":\"secret123\"}").andExpect(status().isCreated());

        register("{\"email\":\"BOB@Example.com\",\"password\":\"another456\"}")
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(409));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"email\":\"not-an-email\",\"password\":\"secret123\"}",
            "{\"email\":\"\",\"password\":\"secret123\"}",
            "{\"password\":\"secret123\"}",
            "{\"email\":\"a@example.com\",\"password\":\"short1\"}",
            "{\"email\":\"a@example.com\",\"password\":\"onlyletters\"}",
            "{\"email\":\"a@example.com\",\"password\":\"123456789\"}",
            "{\"email\":\"a@example.com\"}"
    })
    void rejectsInvalidInputWith400ProblemDetails(String json) throws Exception {
        register(json)
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errors").isNotEmpty());

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM users", Integer.class)).isZero();
    }

    @Test
    void rejectsAPasswordLongerThan72Characters() throws Exception {
        String tooLong = "a1" + "x".repeat(71);
        register("{\"email\":\"a@example.com\",\"password\":\"" + tooLong + "\"}")
                .andExpect(status().isBadRequest());
    }

    @Test
    void rejectsMalformedJsonWith400() throws Exception {
        register("{not json").andExpect(status().isBadRequest());
    }
}

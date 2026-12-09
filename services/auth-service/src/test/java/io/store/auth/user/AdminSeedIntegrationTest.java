package io.store.auth.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import io.store.auth.TestJwtKeys;
import tools.jackson.databind.json.JsonMapper;

/** The seed runs at start-up with these settings; each test restores that state first. */
@SpringBootTest(properties = {
        "app.initial-admin.email=Admin@Example.com",
        "app.initial-admin.password=adminpass1" })
@AutoConfigureMockMvc
@Testcontainers
class AdminSeedIntegrationTest {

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

    @Autowired
    private AdminSeeder seeder;

    private final JsonMapper json = JsonMapper.builder().build();

    @BeforeEach
    void freshSeed() {
        jdbc.update("DELETE FROM users");
        seeder.run(null);
    }

    private List<Map<String, Object>> adminRows() {
        return jdbc.queryForList("SELECT role, password_hash FROM users WHERE email = 'admin@example.com'");
    }

    @Test
    void createsOneAdminWithAHashedPasswordAndLowerCaseEmail() {
        List<Map<String, Object>> rows = adminRows();

        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).get("role")).isEqualTo("ADMIN");
        assertThat((String) rows.get(0).get("password_hash")).startsWith("$2").isNotEqualTo("adminpass1");
    }

    @Test
    void theSeededAdminCanLogInAndGetsAnAdminToken() throws Exception {
        String body = mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"admin@example.com\",\"password\":\"adminpass1\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        String token = json.readTree(body).get("accessToken").asString();
        assertThat(decoder.decode(token).getClaimAsString("role")).isEqualTo("ADMIN");
    }

    @Test
    void runningTheSeedAgainChangesNothing() {
        String before = (String) adminRows().get(0).get("password_hash");

        seeder.run(null);
        seeder.run(null);

        assertThat(adminRows()).hasSize(1);
        assertThat(adminRows().get(0).get("password_hash")).isEqualTo(before);
    }

    @Test
    void anExistingCustomerWithTheSameEmailIsNotPromotedOrChanged() throws Exception {
        jdbc.update("DELETE FROM users");
        mockMvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"admin@example.com\",\"password\":\"customer1\"}"))
                .andExpect(status().isCreated());
        String before = (String) adminRows().get(0).get("password_hash");

        seeder.run(null);

        assertThat(adminRows()).hasSize(1);
        assertThat(adminRows().get(0).get("role")).isEqualTo("CUSTOMER");
        assertThat(adminRows().get(0).get("password_hash")).isEqualTo(before);
    }

    @Test
    void registrationStillCannotCreateAnAdmin() throws Exception {
        mockMvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"mallory@example.com\",\"password\":\"secret123\",\"role\":\"ADMIN\"}"))
                .andExpect(status().isCreated());

        assertThat(jdbc.queryForObject("SELECT role FROM users WHERE email = 'mallory@example.com'", String.class))
                .isEqualTo("CUSTOMER");
    }
}

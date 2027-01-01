package io.store.auth.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.UUID;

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
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import io.store.auth.TestJwtKeys;
import io.store.auth.token.TokenService;
import io.store.auth.user.Role;
import io.store.auth.user.User;
import io.store.auth.user.UserRepository;
import tools.jackson.databind.json.JsonMapper;

/** The admin customer summary for the dashboard (ADR-0010) against a real MySQL. */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class AdminUserSummaryIntegrationTest {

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
    private UserRepository users;
    @Autowired
    private PasswordEncoder encoder;
    @Autowired
    private TokenService tokenService;

    private final JsonMapper json = JsonMapper.builder().build();

    private User admin;

    private static final String SUMMARY = "/api/v1/admin/users/summary";

    @BeforeEach
    void emptyShop() {
        jdbc.update("DELETE FROM users");
        admin = users.save(new User("admin@example.com", encoder.encode("adminpass1"), Role.ADMIN));
    }

    private String bearer(User user) {
        return "Bearer " + tokenService.issueAccessToken(user).value();
    }

    private ResultActions as(User user, String method, String url) throws Exception {
        var request = method.equals("POST") ? post(url) : get(url);
        return mockMvc.perform(request.header("Authorization", bearer(user)));
    }

    /** A customer registered {@code minutesAgo} minutes ago, locked or not. */
    private User customer(String email, boolean locked, int minutesAgo) {
        User user = users.save(new User(email, encoder.encode("secret123"), Role.CUSTOMER));
        jdbc.update("UPDATE users SET created_at = NOW(6) - INTERVAL ? MINUTE, status = ? WHERE id = ?", minutesAgo,
                locked ? "LOCKED" : "ACTIVE", user.getId().toString());
        return user;
    }

    private static final int DAY = 24 * 60;

    // ---- roles ----

    @Test
    void visitorsGet401AndCustomersGet403() throws Exception {
        User bob = customer("bob@example.com", false, 5);
        mockMvc.perform(get(SUMMARY)).andExpect(status().isUnauthorized());
        as(bob, "GET", SUMMARY).andExpect(status().isForbidden());
    }

    // ---- counts ----

    @Test
    void noCustomersGivesZerosNotAnError() throws Exception {
        as(admin, "GET", SUMMARY).andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0))
                .andExpect(jsonPath("$.active").value(0))
                .andExpect(jsonPath("$.locked").value(0))
                .andExpect(jsonPath("$.registeredLast7Days").value(0))
                .andExpect(jsonPath("$.generatedAt").exists());
    }

    @Test
    void countsTotalActiveLockedAndRecentCustomers() throws Exception {
        customer("a@example.com", false, 5);             // active, recent
        customer("b@example.com", false, 3 * DAY);       // active, recent
        customer("c@example.com", false, 10 * DAY);      // active, old
        customer("d@example.com", true, 2 * DAY);        // locked, recent
        customer("e@example.com", true, 40 * DAY);       // locked, old
        users.save(new User("admin2@example.com", encoder.encode("adminpass1"), Role.ADMIN)); // recent, not a customer

        as(admin, "GET", SUMMARY).andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(5))
                .andExpect(jsonPath("$.active").value(3))
                .andExpect(jsonPath("$.locked").value(2))
                .andExpect(jsonPath("$.registeredLast7Days").value(3));
    }

    @Test
    void adminsAreNeverCounted() throws Exception {
        users.save(new User("admin3@example.com", encoder.encode("adminpass1"), Role.ADMIN));
        jdbc.update("UPDATE users SET status = 'LOCKED' WHERE email = 'admin3@example.com'");

        as(admin, "GET", SUMMARY).andExpect(jsonPath("$.total").value(0)).andExpect(jsonPath("$.locked").value(0))
                .andExpect(jsonPath("$.registeredLast7Days").value(0));
    }

    @Test
    void theSevenDayEdgeIsHandledCorrectly() throws Exception {
        customer("in@example.com", false, 7 * DAY - 5);
        customer("out@example.com", false, 7 * DAY + 5);

        as(admin, "GET", SUMMARY).andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.registeredLast7Days").value(1));
    }

    @Test
    void lockingThroughTheApiMovesACustomerFromActiveToLocked() throws Exception {
        User alice = customer("alice@example.com", false, 5);
        as(admin, "GET", SUMMARY).andExpect(jsonPath("$.active").value(1)).andExpect(jsonPath("$.locked").value(0));

        as(admin, "POST", "/api/v1/admin/users/" + alice.getId() + "/lock").andExpect(status().isOk());

        as(admin, "GET", SUMMARY).andExpect(jsonPath("$.total").value(1)).andExpect(jsonPath("$.active").value(0))
                .andExpect(jsonPath("$.locked").value(1));
    }

    @Test
    void theSummaryRouteDoesNotClashWithTheUserRoutes() throws Exception {
        User alice = customer("alice@example.com", false, 5);
        as(admin, "GET", "/api/v1/admin/users").andExpect(status().isOk()).andExpect(jsonPath("$.totalItems").value(2));
        as(admin, "POST", "/api/v1/admin/users/" + alice.getId() + "/unlock").andExpect(status().isOk());
        as(admin, "GET", SUMMARY).andExpect(status().isOk());
    }

    @Test
    void aCustomerRegisteredExactlyAtTheStartOfThePeriodIsIncluded() {
        User exact = customer("exact@example.com", false, 5);
        java.time.Instant registered = users.findById(exact.getId()).orElseThrow().getCreatedAt();

        assertThat(users.customerCounts(registered).getRecent()).isEqualTo(1);
        assertThat(users.customerCounts(registered.plusNanos(1_000)).getRecent()).isZero();
    }

    // ---- the plan ----

    @Test
    void theSummaryQueryIsAnsweredFromTheCoveringIndex() {
        // a few thousand rows, so MySQL chooses by cost like it would in real use
        jdbc.update("INSERT /*+ SET_VAR(cte_max_recursion_depth=5000) */ INTO users (id, email, password_hash, role, "
                + "status, created_at) WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < 3000) "
                + "SELECT UUID(), CONCAT('u', i, '@example.com'), 'x', 'CUSTOMER', ELT(1 + i % 2, 'ACTIVE', 'LOCKED'), "
                + "NOW(6) - INTERVAL i MINUTE FROM n");
        jdbc.execute("ANALYZE TABLE users");

        Map<String, Object> plan = jdbc.queryForList("EXPLAIN SELECT COUNT(*), "
                + "SUM(CASE WHEN status = 'ACTIVE' THEN 1 ELSE 0 END), SUM(CASE WHEN status = 'LOCKED' THEN 1 ELSE 0 END), "
                + "SUM(CASE WHEN created_at >= NOW(6) - INTERVAL 7 DAY THEN 1 ELSE 0 END) FROM users "
                + "WHERE role = 'CUSTOMER'").get(0);
        assertThat(plan.get("key")).as(plan.toString()).isEqualTo("ix_users_role_status_created");
        assertThat(String.valueOf(plan.get("Extra"))).as(plan.toString()).contains("Using index");
    }
}

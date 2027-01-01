package io.store.auth.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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

/** Admin user management against a real MySQL: list, lock, unlock and what a lock does to login and refresh. */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class AdminUserIntegrationTest {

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
    private User otherAdmin;
    private User alice;
    private User bob;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM users");
        admin = users.save(new User("admin@example.com", encoder.encode("adminpass1"), Role.ADMIN));
        otherAdmin = users.save(new User("admin2@example.com", encoder.encode("adminpass1"), Role.ADMIN));
        alice = users.save(new User("alice@example.com", encoder.encode("secret123"), Role.CUSTOMER));
        bob = users.save(new User("bob@example.com", encoder.encode("secret123"), Role.CUSTOMER));
    }

    private String bearer(User user) {
        return "Bearer " + tokenService.issueAccessToken(user).value();
    }

    private ResultActions as(User user, String method, String url) throws Exception {
        var request = method.equals("POST") ? post(url) : get(url);
        return mockMvc.perform(request.header("Authorization", bearer(user)));
    }

    private ResultActions login(String email, String password) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"));
    }

    private String loginAndGetRefreshToken(String email) throws Exception {
        String body = login(email, "secret123").andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString();
        return json.readTree(body).get("refreshToken").asString();
    }

    private ResultActions refresh(String token) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                .content("{\"refreshToken\":\"" + token + "\"}"));
    }

    // ---- roles ----

    @Test
    void visitorsGet401AndCustomersGet403OnEveryUserEndpoint() throws Exception {
        String id = alice.getId().toString();
        mockMvc.perform(get("/api/v1/admin/users")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/admin/users/" + id + "/lock")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/admin/users/" + id + "/unlock")).andExpect(status().isUnauthorized());

        as(bob, "GET", "/api/v1/admin/users").andExpect(status().isForbidden());
        as(bob, "POST", "/api/v1/admin/users/" + id + "/lock").andExpect(status().isForbidden());
        as(bob, "POST", "/api/v1/admin/users/" + id + "/unlock").andExpect(status().isForbidden());
        assertThat(users.findById(alice.getId()).orElseThrow().isLocked()).isFalse();
    }

    // ---- list ----

    @Test
    void listReturnsEveryoneNewestFirstWithoutPasswordHashes() throws Exception {
        String body = as(admin, "GET", "/api/v1/admin/users").andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(4))
                .andExpect(jsonPath("$.items.length()").value(4))
                .andExpect(jsonPath("$.items[0].status").value("ACTIVE"))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("password").doesNotContain("hash").doesNotContain("$2");

        var items = json.readTree(body).get("items");
        for (int i = 1; i < items.size(); i++) {
            assertThat(items.get(i - 1).get("createdAt").asString())
                    .isGreaterThanOrEqualTo(items.get(i).get("createdAt").asString());
        }
    }

    @Test
    void listPagesAndCapsTheSize() throws Exception {
        as(admin, "GET", "/api/v1/admin/users?size=3&page=0").andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(3))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.totalItems").value(4));
        as(admin, "GET", "/api/v1/admin/users?size=3&page=1").andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.page").value(1));
        as(admin, "GET", "/api/v1/admin/users?size=100000").andExpect(status().isOk())
                .andExpect(jsonPath("$.size").value(100));
        as(admin, "GET", "/api/v1/admin/users?size=0&page=-4").andExpect(status().isOk())
                .andExpect(jsonPath("$.size").value(1)).andExpect(jsonPath("$.page").value(0));
    }

    @Test
    void listFiltersByRoleAndStatus() throws Exception {
        as(admin, "POST", "/api/v1/admin/users/" + alice.getId() + "/lock").andExpect(status().isOk());

        as(admin, "GET", "/api/v1/admin/users?role=ADMIN").andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(2));
        as(admin, "GET", "/api/v1/admin/users?status=LOCKED").andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].email").value("alice@example.com"));
        as(admin, "GET", "/api/v1/admin/users?role=CUSTOMER&status=ACTIVE").andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].email").value("bob@example.com"));
        as(admin, "GET", "/api/v1/admin/users?role=ADMIN&status=LOCKED").andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(0));
    }

    @Test
    void anUnknownFilterValueIsA400() throws Exception {
        as(admin, "GET", "/api/v1/admin/users?role=SUPERUSER").andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
        as(admin, "GET", "/api/v1/admin/users?status=BANNED").andExpect(status().isBadRequest());
    }

    // ---- lock ----

    @Test
    void lockingBlocksLoginButOnlyAfterTheRightPassword() throws Exception {
        login("alice@example.com", "secret123").andExpect(status().isOk());

        as(admin, "POST", "/api/v1/admin/users/" + alice.getId() + "/lock").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("LOCKED"))
                .andExpect(jsonPath("$.email").value("alice@example.com"));

        login("alice@example.com", "secret123").andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.title").value("Account locked"));
        // A wrong password must not reveal that the account is locked.
        login("alice@example.com", "wrong-pass1").andExpect(status().isUnauthorized());
        login("nobody@example.com", "wrong-pass1").andExpect(status().isUnauthorized());
    }

    @Test
    void lockingRevokesRefreshTokensAndRefreshIsRefused() throws Exception {
        String refreshToken = loginAndGetRefreshToken("alice@example.com");

        as(admin, "POST", "/api/v1/admin/users/" + alice.getId() + "/lock").andExpect(status().isOk());

        Integer active = jdbc.queryForObject(
                "SELECT COUNT(*) FROM refresh_tokens WHERE user_id = ? AND revoked_at IS NULL", Integer.class,
                alice.getId().toString());
        assertThat(active).isZero();
        refresh(refreshToken).andExpect(status().isUnauthorized());
    }

    @Test
    void refreshIsRefusedForALockedUserEvenIfTheTokenIsStillActive() throws Exception {
        String refreshToken = loginAndGetRefreshToken("alice@example.com");
        // Lock the row directly, so the token is still active and only the status check can stop the refresh.
        jdbc.update("UPDATE users SET status = 'LOCKED' WHERE id = ?", alice.getId().toString());

        refresh(refreshToken).andExpect(status().isUnauthorized());
    }

    @Test
    void lockingOnlyAffectsThatUser() throws Exception {
        String bobsToken = loginAndGetRefreshToken("bob@example.com");

        as(admin, "POST", "/api/v1/admin/users/" + alice.getId() + "/lock").andExpect(status().isOk());

        refresh(bobsToken).andExpect(status().isOk());
        login("bob@example.com", "secret123").andExpect(status().isOk());
    }

    @Test
    void anAccessTokenIssuedBeforeTheLockKeepsWorkingUntilItExpires() throws Exception {
        // The known limit written in ADR-0010: this test documents it, it is not a feature.
        String aliceToken = bearer(alice);

        as(admin, "POST", "/api/v1/admin/users/" + alice.getId() + "/lock").andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/auth/me").header("Authorization", aliceToken)).andExpect(status().isOk());
    }

    @Test
    void lockingTwiceIsHarmless() throws Exception {
        as(admin, "POST", "/api/v1/admin/users/" + alice.getId() + "/lock").andExpect(status().isOk());
        as(admin, "POST", "/api/v1/admin/users/" + alice.getId() + "/lock").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("LOCKED"));
    }

    @Test
    void anAdminCannotLockThemselvesOrAnotherAdmin() throws Exception {
        as(admin, "POST", "/api/v1/admin/users/" + admin.getId() + "/lock").andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.detail").value("You cannot lock your own account."));
        as(admin, "POST", "/api/v1/admin/users/" + otherAdmin.getId() + "/lock").andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("Admin accounts cannot be locked."));

        assertThat(users.findById(admin.getId()).orElseThrow().isLocked()).isFalse();
        assertThat(users.findById(otherAdmin.getId()).orElseThrow().isLocked()).isFalse();
        login("admin2@example.com", "adminpass1").andExpect(status().isOk());
    }

    @Test
    void anUnknownOrMalformedIdIs404Or400() throws Exception {
        as(admin, "POST", "/api/v1/admin/users/" + UUID.randomUUID() + "/lock").andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
        as(admin, "POST", "/api/v1/admin/users/" + UUID.randomUUID() + "/unlock").andExpect(status().isNotFound());
        as(admin, "POST", "/api/v1/admin/users/not-a-uuid/lock").andExpect(status().isBadRequest());
    }

    // ---- unlock ----

    @Test
    void unlockingLetsTheUserLogInAgain() throws Exception {
        as(admin, "POST", "/api/v1/admin/users/" + alice.getId() + "/lock").andExpect(status().isOk());
        login("alice@example.com", "secret123").andExpect(status().isForbidden());

        as(admin, "POST", "/api/v1/admin/users/" + alice.getId() + "/unlock").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));

        login("alice@example.com", "secret123").andExpect(status().isOk());
    }

    @Test
    void unlockingAnActiveUserIsHarmless() throws Exception {
        as(admin, "POST", "/api/v1/admin/users/" + alice.getId() + "/unlock").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));
    }
}

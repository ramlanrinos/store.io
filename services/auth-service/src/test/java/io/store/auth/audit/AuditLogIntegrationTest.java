package io.store.auth.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.lang.reflect.Method;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.repository.CrudRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import io.store.auth.TestJwtKeys;
import io.store.auth.token.TokenService;
import io.store.auth.user.Role;
import io.store.auth.user.User;
import io.store.auth.user.UserRepository;
import io.store.auth.user.UserService;

/** The audit log against a real MySQL: what is written, what is not, and that it cannot be changed through the API. */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class AuditLogIntegrationTest {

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
    @Autowired
    private UserService userService;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @MockitoSpyBean
    private AuditLog auditLog;

    private User admin;
    private User otherAdmin;
    private User alice;
    private User bob;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM audit_log");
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
        var request = switch (method) {
            case "POST" -> post(url);
            case "PUT" -> put(url);
            case "PATCH" -> patch(url);
            case "DELETE" -> delete(url);
            default -> get(url);
        };
        return mockMvc.perform(request.header("Authorization", bearer(user)));
    }

    private void lock(User actor, User target) throws Exception {
        as(actor, "POST", "/api/v1/admin/users/" + target.getId() + "/lock").andExpect(status().isOk());
    }

    private void unlock(User actor, User target) throws Exception {
        as(actor, "POST", "/api/v1/admin/users/" + target.getId() + "/unlock").andExpect(status().isOk());
    }

    private int auditRows() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM audit_log", Integer.class);
    }

    // ---- what is written ----

    @Test
    void lockWritesOneEntryWithTheActorFromTheToken() throws Exception {
        lock(admin, alice);

        assertThat(auditRows()).isEqualTo(1);
        var row = jdbc.queryForMap("SELECT * FROM audit_log");
        assertThat(row.get("actor_id")).isEqualTo(admin.getId().toString());
        assertThat(row.get("action")).isEqualTo("USER_LOCKED");
        assertThat(row.get("target_type")).isEqualTo("USER");
        assertThat(row.get("target_id")).isEqualTo(alice.getId().toString());
        assertThat(row.get("details")).isEqualTo("email=alice@example.com");
        assertThat(row.get("created_at")).isNotNull();
    }

    @Test
    void unlockWritesOneEntryWithTheActorFromTheToken() throws Exception {
        lock(admin, alice);
        unlock(otherAdmin, alice);

        assertThat(auditRows()).isEqualTo(2);
        var row = jdbc.queryForMap("SELECT * FROM audit_log WHERE action = 'USER_UNLOCKED'");
        assertThat(row.get("actor_id")).isEqualTo(otherAdmin.getId().toString());
        assertThat(row.get("target_id")).isEqualTo(alice.getId().toString());
    }

    @Test
    void aRepeatThatChangesNothingWritesNothing() throws Exception {
        unlock(admin, alice); // already active
        assertThat(auditRows()).isZero();

        lock(admin, alice);
        lock(admin, alice); // already locked
        assertThat(auditRows()).isEqualTo(1);

        unlock(admin, alice);
        unlock(admin, alice); // already active again
        assertThat(auditRows()).isEqualTo(2);
    }

    @Test
    void refusedActionsWriteNothing() throws Exception {
        as(admin, "POST", "/api/v1/admin/users/" + admin.getId() + "/lock").andExpect(status().isConflict());
        as(admin, "POST", "/api/v1/admin/users/" + otherAdmin.getId() + "/lock").andExpect(status().isConflict());
        as(admin, "POST", "/api/v1/admin/users/" + UUID.randomUUID() + "/lock").andExpect(status().isNotFound());
        as(admin, "POST", "/api/v1/admin/users/" + UUID.randomUUID() + "/unlock").andExpect(status().isNotFound());
        as(bob, "POST", "/api/v1/admin/users/" + alice.getId() + "/lock").andExpect(status().isForbidden());

        assertThat(auditRows()).isZero();
    }

    @Test
    void creatingTheSeededAdminIsNotLogged() {
        assertThat(userService.createAdminIfAbsent("seed@example.com", "adminpass1")).isTrue();

        assertThat(auditRows()).isZero();
    }

    // ---- same transaction ----

    @Test
    void ifTheAuditEntryCannotBeWrittenTheLockIsRolledBack() throws Exception {
        String refreshToken = mockMvc.perform(post("/api/v1/auth/login")
                .contentType("application/json").content("{\"email\":\"alice@example.com\",\"password\":\"secret123\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(refreshToken).contains("refreshToken");
        // The stubbing call goes through the transactional proxy, so it needs a transaction (MANDATORY) too.
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> doThrow(
                new IllegalStateException("audit down")).when(auditLog).record(any(), any(), any(), any(), any()));

        assertThatThrownBy(() -> as(admin, "POST", "/api/v1/admin/users/" + alice.getId() + "/lock"))
                .hasRootCauseMessage("audit down");

        assertThat(users.findById(alice.getId()).orElseThrow().isLocked()).isFalse();
        Integer active = jdbc.queryForObject(
                "SELECT COUNT(*) FROM refresh_tokens WHERE user_id = ? AND revoked_at IS NULL", Integer.class,
                alice.getId().toString());
        assertThat(active).isEqualTo(1);
        assertThat(auditRows()).isZero();
    }

    @Test
    void recordingWithoutATransactionFailsInsteadOfWritingAlone() {
        assertThatThrownBy(() -> auditLog.record(admin.getId(), AuditAction.USER_LOCKED, "USER",
                alice.getId().toString(), null)).isInstanceOf(IllegalTransactionStateException.class);

        assertThat(auditRows()).isZero();
    }

    // ---- read API ----

    @Test
    void readIsAdminOnly() throws Exception {
        mockMvc.perform(get("/api/v1/admin/audit")).andExpect(status().isUnauthorized());
        as(bob, "GET", "/api/v1/admin/audit").andExpect(status().isForbidden());
        as(admin, "GET", "/api/v1/admin/audit").andExpect(status().isOk());
    }

    @Test
    void readReturnsNewestFirstAndPages() throws Exception {
        lock(admin, alice);
        lock(admin, bob);
        unlock(admin, alice);

        as(admin, "GET", "/api/v1/admin/audit").andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(3))
                .andExpect(jsonPath("$.items[0].action").value("USER_UNLOCKED"))
                .andExpect(jsonPath("$.items[1].targetId").value(bob.getId().toString()))
                .andExpect(jsonPath("$.items[2].targetId").value(alice.getId().toString()))
                .andExpect(jsonPath("$.items[0].actorId").value(admin.getId().toString()));

        as(admin, "GET", "/api/v1/admin/audit?size=2&page=0").andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.totalPages").value(2));
        as(admin, "GET", "/api/v1/admin/audit?size=2&page=1").andExpect(jsonPath("$.items.length()").value(1));
        as(admin, "GET", "/api/v1/admin/audit?size=100000").andExpect(jsonPath("$.size").value(100));
    }

    @Test
    void readFiltersByActionAndActor() throws Exception {
        lock(admin, alice);
        lock(otherAdmin, bob);
        unlock(otherAdmin, alice);

        as(admin, "GET", "/api/v1/admin/audit?action=USER_LOCKED").andExpect(jsonPath("$.totalItems").value(2));
        as(admin, "GET", "/api/v1/admin/audit?action=USER_UNLOCKED").andExpect(jsonPath("$.totalItems").value(1));
        as(admin, "GET", "/api/v1/admin/audit?actor=" + otherAdmin.getId())
                .andExpect(jsonPath("$.totalItems").value(2));
        as(admin, "GET", "/api/v1/admin/audit?actor=" + otherAdmin.getId() + "&action=USER_LOCKED")
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].targetId").value(bob.getId().toString()));
        as(admin, "GET", "/api/v1/admin/audit?actor=" + UUID.randomUUID())
                .andExpect(jsonPath("$.totalItems").value(0));
    }

    @Test
    void readRejectsBadFilterValues() throws Exception {
        as(admin, "GET", "/api/v1/admin/audit?action=DROP_TABLE").andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
        as(admin, "GET", "/api/v1/admin/audit?actor=not-a-uuid").andExpect(status().isBadRequest());
    }

    // ---- no way to change the log ----

    @Test
    void thereIsNoEndpointThatWritesChangesOrDeletesEntries() throws Exception {
        lock(admin, alice);
        String rowBefore = jdbc.queryForMap("SELECT * FROM audit_log").toString();

        for (String method : new String[] { "POST", "PUT", "PATCH", "DELETE" }) {
            as(admin, method, "/api/v1/admin/audit").andExpect(status().is4xxClientError());
            as(admin, method, "/api/v1/admin/audit/1").andExpect(status().is4xxClientError());
        }

        assertThat(auditRows()).isEqualTo(1);
        assertThat(jdbc.queryForMap("SELECT * FROM audit_log").toString()).isEqualTo(rowBefore);
    }

    @Test
    void theRepositoryOffersNoUpdateOrDeleteMethod() {
        assertThat(CrudRepository.class.isAssignableFrom(AuditEntryRepository.class)).isFalse();
        for (Method m : AuditEntryRepository.class.getMethods()) {
            assertThat(m.getName()).doesNotStartWith("delete").doesNotStartWith("remove")
                    .doesNotStartWith("update");
        }
    }
}

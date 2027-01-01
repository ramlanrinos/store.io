package io.store.auth;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

/** Starts a real MySQL 8.4 in Docker and checks that Flyway applied the migrations. */
@SpringBootTest
@Testcontainers
class FlywayMigrationTest {

    @Container
    @ServiceConnection
    static MySQLContainer mysql = new MySQLContainer("mysql:8.4");

    @DynamicPropertySource
    static void keys(DynamicPropertyRegistry registry) {
        io.store.auth.TestJwtKeys.register(registry);
    }

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void baselineMigrationIsApplied() {
        Integer applied = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE version = '1' AND success = 1",
                Integer.class);
        assertThat(applied).isEqualTo(1);
    }

    @Test
    void usersMigrationIsApplied() {
        Integer applied = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE version = '2' AND success = 1",
                Integer.class);
        assertThat(applied).isEqualTo(1);
    }

    @Test
    void refreshTokensMigrationIsApplied() {
        Integer applied = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE version = '3' AND success = 1",
                Integer.class);
        assertThat(applied).isEqualTo(1);
    }

    @Test
    void userStatusMigrationIsApplied() {
        Integer applied = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE version = '4' AND success = 1",
                Integer.class);
        assertThat(applied).isEqualTo(1);
    }

    @Test
    void aUserInsertedWithoutAStatusIsActiveAndABadStatusIsRejected() {
        jdbcTemplate.update("DELETE FROM users WHERE email = 'status-check@example.com'");
        jdbcTemplate.update("INSERT INTO users (id, email, password_hash, role, created_at) "
                + "VALUES (UUID(), 'status-check@example.com', 'hash', 'CUSTOMER', NOW(6))");
        String status = jdbcTemplate.queryForObject(
                "SELECT status FROM users WHERE email = 'status-check@example.com'", String.class);
        assertThat(status).isEqualTo("ACTIVE");

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbcTemplate.update(
                "UPDATE users SET status = 'BANNED' WHERE email = 'status-check@example.com'"))
                .hasMessageContaining("ck_users_status");
        jdbcTemplate.update("DELETE FROM users WHERE email = 'status-check@example.com'");
    }

    @Test
    void auditLogMigrationIsApplied() {
        Integer applied = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE version = '5' AND success = 1",
                Integer.class);
        assertThat(applied).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM audit_log", Integer.class)).isZero();
    }

    @Test
    void theSummaryIndexExists() {
        Integer applied = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE version = '6' AND success = 1", Integer.class);
        Integer indexes = jdbcTemplate.queryForObject("SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics "
                + "WHERE table_schema = DATABASE() AND table_name = 'users' AND index_name = 'ix_users_role_status_created'", Integer.class);
        assertThat(applied).isEqualTo(1);
        assertThat(indexes).isEqualTo(1);
    }
}

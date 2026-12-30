package io.store.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

/**
 * Starts a real MySQL 8.4 in Docker and checks that Flyway applied the migrations and that the payments table refuses
 * bad data on its own (ADR-0009): one payment per idempotency key, one live payment per order, and sane values.
 */
@SpringBootTest
@Testcontainers
class FlywayMigrationTest {

    private static final String C1 = "00000000-0000-4000-8000-000000000001";

    @Container
    @ServiceConnection
    static MySQLContainer mysql = new MySQLContainer("mysql:8.4");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
    }

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void baselineMigrationIsApplied() {
        assertThat(applied("1")).isEqualTo(1);
    }

    @Test
    void paymentsMigrationIsApplied() {
        assertThat(applied("2")).isEqualTo(1);
    }

    @Test
    void transactionsMigrationIsApplied() {
        assertThat(applied("3")).isEqualTo(1);
    }

    @Test
    void aPaymentHasOneChargeAndAtMostOneRefund() {
        insert(301, "tx-key", null, "REFUNDED");
        Long paymentId = jdbc.queryForObject("SELECT id FROM payments WHERE idempotency_key = 'tx-key'", Long.class);
        jdbc.update("INSERT INTO transactions (payment_id, type, amount, outcome) VALUES (?, 'CHARGE', 10.00, 'SUCCEEDED')",
                paymentId);
        jdbc.update("INSERT INTO transactions (payment_id, type, amount, outcome) VALUES (?, 'REFUND', 10.00, 'SUCCEEDED')",
                paymentId);

        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO transactions (payment_id, type, amount, outcome) VALUES (?, 'REFUND', 10.00, 'SUCCEEDED')",
                paymentId))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("uq_transactions_payment_type");
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO transactions (payment_id, type, amount, outcome) VALUES (?, 'CHARGE', 10.00, 'SUCCEEDED')",
                paymentId))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("uq_transactions_payment_type");
    }

    @Test
    void theSameIdempotencyKeyCannotCreateTwoPayments() {
        insert(101, "key-same", 101L, "PENDING");
        assertThatThrownBy(() -> insert(102, "key-same", 102L, "PENDING"))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("uq_payments_idempotency_key");
    }

    @Test
    void anOrderCanHaveOnlyOneLivePayment() {
        insert(201, "key-a", 201L, "PENDING");
        assertThatThrownBy(() -> insert(201, "key-b", 201L, "SUCCEEDED"))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("uq_payments_active_order");
    }

    @Test
    void anOrderCanHaveManyFailedPaymentsBecauseTheyAreNotLive() {
        insert(301, "key-f1", null, "FAILED");
        insert(301, "key-f2", null, "FAILED");
        insert(301, "key-ok", 301L, "SUCCEEDED");
    }

    @Test
    void databaseRejectsBadValues() {
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO payments (order_id, customer_id, amount, scenario, status, idempotency_key, request_hash)
                VALUES (401, ?, 0.00, 'SUCCESS', 'FAILED', 'key-zero', ?)""", C1, "a".repeat(64)))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("ck_payments_amount");
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO payments (order_id, customer_id, amount, scenario, status, idempotency_key, request_hash)
                VALUES (402, ?, 10.00, 'CARD', 'FAILED', 'key-card', ?)""", C1, "a".repeat(64)))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("ck_payments_scenario");
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO payments (order_id, customer_id, amount, scenario, status, idempotency_key, request_hash)
                VALUES (403, ?, 10.00, 'SUCCESS', 'DONE', 'key-status', ?)""", C1, "a".repeat(64)))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("ck_payments_status");
    }

    @Test
    void thereIsNoColumnThatCouldHoldCardData() {
        var columns = jdbc.queryForList("""
                SELECT column_name FROM information_schema.columns
                WHERE table_schema = DATABASE() AND table_name IN ('payments', 'transactions')""", String.class);
        assertThat(columns).noneMatch(c -> c.toLowerCase().contains("card") || c.toLowerCase().contains("pan")
                || c.toLowerCase().contains("cvv"));
    }

    private Integer applied(String version) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE version = ? AND success = 1", Integer.class, version);
    }

    private void insert(long orderId, String key, Long activeOrderId, String status) {
        jdbc.update("""
                INSERT INTO payments (order_id, customer_id, amount, scenario, status, idempotency_key, request_hash,
                                      active_order_id)
                VALUES (?, ?, 10.00, 'SUCCESS', ?, ?, ?, ?)""",
                orderId, C1, status, key, "a".repeat(64), activeOrderId);
    }
}

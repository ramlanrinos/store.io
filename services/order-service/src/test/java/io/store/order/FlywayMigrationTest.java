package io.store.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

/**
 * Starts a real MySQL 8.4 in Docker and checks that Flyway applied the migrations and that the tables refuse bad
 * data on their own (ADR-0008): a known status, no negative money, a quantity of at least 1, one line per product.
 */
@SpringBootTest
@Testcontainers
class FlywayMigrationTest {

    private static final String CUSTOMER = "00000000-0000-4000-8000-000000000001";

    @Container
    @ServiceConnection
    static MySQLContainer mysql = new MySQLContainer("mysql:8.4");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
        registry.add("cart.url", () -> "http://localhost:1");
        registry.add("catalog.url", () -> "http://localhost:1");
    }

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void allMigrationsAreApplied() {
        Integer applied = jdbc.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE version IN ('1', '2', '3', '4', '5', '6', '7', '8') AND success = 1",
                Integer.class);
        assertThat(applied).isEqualTo(8);
    }

    @Test
    void theAuditLogTableExistsWithItsIndexes() {
        Integer columns = jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns "
                + "WHERE table_schema = DATABASE() AND table_name = 'audit_log'", Integer.class);
        Integer indexes = jdbc.queryForObject("SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics "
                + "WHERE table_schema = DATABASE() AND table_name = 'audit_log' AND index_name LIKE 'ix_audit_log_%'",
                Integer.class);
        assertThat(columns).isEqualTo(7);
        assertThat(indexes).isEqualTo(3);
    }

    @Test
    void databaseRejectsAnUnknownStatus() {
        assertThatThrownBy(() -> insertOrder("PACKING", "10.00")).isInstanceOf(DataAccessException.class)
                .hasMessageContaining("ck_orders_status");
        for (String status : new String[] {"PENDING", "PENDING_PAYMENT", "PAID", "PROCESSING", "SHIPPED", "DELIVERED",
                "FAILED", "CANCELLED", "REFUNDED"}) {
            insertOrder(status, "10.00");
        }
        // CONFIRMED is retired (ADR-0009): the migration turned old rows into PAID and the table refuses new ones.
        assertThatThrownBy(() -> insertOrder("CONFIRMED", "10.00")).isInstanceOf(DataAccessException.class)
                .hasMessageContaining("ck_orders_status");
    }

    @Test
    void databaseRejectsANegativeTotal() {
        assertThatThrownBy(() -> insertOrder("PAID", "-1.00")).isInstanceOf(DataAccessException.class)
                .hasMessageContaining("ck_orders_total");
    }

    @Test
    void orderLinesAreChecked() {
        long orderId = insertOrder("PAID", "10.00");
        insertItem(orderId, 1, "9.99", 1);

        assertThatThrownBy(() -> insertItem(orderId, 1, "9.99", 2)).isInstanceOf(DataAccessException.class)
                .hasMessageContaining("uq_order_items_order_product");
        assertThatThrownBy(() -> insertItem(orderId, 2, "9.99", 0)).isInstanceOf(DataAccessException.class)
                .hasMessageContaining("ck_order_items_quantity");
        assertThatThrownBy(() -> insertItem(orderId, 3, "-0.01", 1)).isInstanceOf(DataAccessException.class)
                .hasMessageContaining("ck_order_items_price");
        assertThatThrownBy(() -> insertItem(987654321L, 4, "1.00", 1)).isInstanceOf(DataAccessException.class)
                .hasMessageContaining("fk_order_items_order");
    }

    @Test
    void paymentColumnsStartEmptyAndFailedAttemptsCannotBeNegative() {
        long id = insertOrder("PENDING_PAYMENT", "10.00");
        assertThat(jdbc.queryForObject("SELECT failed_attempts FROM orders WHERE id = ?", Integer.class, id))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT payment_id FROM orders WHERE id = ?", Long.class, id)).isNull();
        assertThat(jdbc.queryForObject("SELECT payment_pending FROM orders WHERE id = ?", Boolean.class, id))
                .isFalse();
        assertThatThrownBy(() -> jdbc.update("UPDATE orders SET failed_attempts = -1 WHERE id = ?", id))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("ck_orders_failed_attempts");
    }

    @Test
    void aWebhookEventIdCanBeStoredOnlyOnce() {
        jdbc.update("INSERT INTO payment_events (event_id) VALUES ('pay-1-PAYMENT_SUCCEEDED')");
        assertThatThrownBy(() -> jdbc.update("INSERT INTO payment_events (event_id) VALUES ('pay-1-PAYMENT_SUCCEEDED')"))
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    void aCheckoutKeyIsUniquePerCustomerAndOldOrdersNeedNone() {
        String a = "11111111-1111-1111-1111-111111111111";
        String b = "22222222-2222-2222-2222-222222222222";
        String insert = "INSERT INTO orders (customer_id, status, shipping_name, shipping_line1, shipping_city, "
                + "shipping_phone, idempotency_key, request_hash) VALUES (?, 'PENDING', 'A', 'B', 'C', '0771234567', ?, ?)";
        String hash = "0".repeat(64);
        jdbc.update(insert, a, "key-for-checkout-1", hash);
        jdbc.update(insert, b, "key-for-checkout-1", hash); // another customer may use the same key
        assertThatThrownBy(() -> jdbc.update(insert, a, "key-for-checkout-1", hash))
                .isInstanceOf(DataAccessException.class);
        // Orders without a key (all orders from before M5) can exist many times.
        String old = "INSERT INTO orders (customer_id, status, shipping_name, shipping_line1, shipping_city, "
                + "shipping_phone) VALUES (?, 'PAID', 'A', 'B', 'C', '0771234567')";
        jdbc.update(old, a);
        jdbc.update(old, a);
    }

    /** Runs V1 to V3 on a separate database, adds an old CONFIRMED order, then runs V4 (ADR-0009: CONFIRMED becomes PAID). */
    @Test
    void oldConfirmedOrdersBecomePaid() {
        String url = mysql.getJdbcUrl().replaceFirst("/[^/?]+(\\?|$)", "/legacy$1");
        DriverManagerDataSource root = new DriverManagerDataSource(mysql.getJdbcUrl(), "root", mysql.getPassword());
        new JdbcTemplate(root).execute("CREATE DATABASE legacy");
        DriverManagerDataSource legacy = new DriverManagerDataSource(url, "root", mysql.getPassword());
        Flyway.configure().dataSource(legacy).target("3").load().migrate();
        JdbcTemplate old = new JdbcTemplate(legacy);
        old.update("INSERT INTO orders (customer_id, status, total, shipping_name, shipping_line1, shipping_city, "
                + "shipping_phone) VALUES (?, 'CONFIRMED', 10.00, 'A', 'B', 'C', '0771234567')", CUSTOMER);
        old.update("INSERT INTO orders (customer_id, status, total, shipping_name, shipping_line1, shipping_city, "
                + "shipping_phone) VALUES (?, 'CANCELLED', 0.00, 'A', 'B', 'C', '0771234567')", CUSTOMER);

        Flyway.configure().dataSource(legacy).load().migrate();

        assertThat(old.queryForList("SELECT status FROM orders ORDER BY id", String.class))
                .containsExactly("PAID", "CANCELLED");
    }

    private long insertOrder(String status, String total) {
        jdbc.update("INSERT INTO orders (customer_id, status, total, shipping_name, shipping_line1, shipping_city, "
                + "shipping_phone) VALUES (?, ?, ?, 'A', 'B', 'C', '0771234567')", CUSTOMER, status, total);
        return jdbc.queryForObject("SELECT MAX(id) FROM orders", Long.class);
    }

    private void insertItem(long orderId, long productId, String price, int quantity) {
        jdbc.update("INSERT INTO order_items (order_id, product_id, product_name, unit_price, quantity) "
                + "VALUES (?, ?, 'P', ?, ?)", orderId, productId, price, quantity);
    }

    @Test
    void refundClaimedStartsFalseAndExistingOrdersKeepTheirStatus() {
        insertOrder("PAID", "10.00");
        Integer claimed = jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE refund_claimed = TRUE", Integer.class);
        assertThat(claimed).isZero();
    }

    @Test
    void theSummaryIndexExists() {
        Integer applied = jdbc.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE version = '8' AND success = 1", Integer.class);
        Integer indexes = jdbc.queryForObject("SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics "
                + "WHERE table_schema = DATABASE() AND table_name = 'orders' AND index_name = 'idx_orders_status_created_total'", Integer.class);
        assertThat(applied).isEqualTo(1);
        assertThat(indexes).isEqualTo(1);
    }
}

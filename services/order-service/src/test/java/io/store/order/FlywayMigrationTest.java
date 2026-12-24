package io.store.order;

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
                "SELECT COUNT(*) FROM flyway_schema_history WHERE version IN ('1', '2', '3') AND success = 1",
                Integer.class);
        assertThat(applied).isEqualTo(3);
    }

    @Test
    void databaseRejectsAnUnknownStatus() {
        assertThatThrownBy(() -> insertOrder("SHIPPED", "10.00")).isInstanceOf(DataAccessException.class)
                .hasMessageContaining("ck_orders_status");
        insertOrder("PENDING", "0.00");
        insertOrder("CONFIRMED", "10.00");
        insertOrder("CANCELLED", "0.00");
    }

    @Test
    void databaseRejectsANegativeTotal() {
        assertThatThrownBy(() -> insertOrder("CONFIRMED", "-1.00")).isInstanceOf(DataAccessException.class)
                .hasMessageContaining("ck_orders_total");
    }

    @Test
    void orderLinesAreChecked() {
        long orderId = insertOrder("CONFIRMED", "10.00");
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

    private long insertOrder(String status, String total) {
        jdbc.update("INSERT INTO orders (customer_id, status, total, shipping_name, shipping_line1, shipping_city, "
                + "shipping_phone) VALUES (?, ?, ?, 'A', 'B', 'C', '0771234567')", CUSTOMER, status, total);
        return jdbc.queryForObject("SELECT MAX(id) FROM orders", Long.class);
    }

    private void insertItem(long orderId, long productId, String price, int quantity) {
        jdbc.update("INSERT INTO order_items (order_id, product_id, product_name, unit_price, quantity) "
                + "VALUES (?, ?, 'P', ?, ?)", orderId, productId, price, quantity);
    }
}

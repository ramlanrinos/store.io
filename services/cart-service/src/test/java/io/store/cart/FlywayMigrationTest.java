package io.store.cart;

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
 * Starts a real MySQL 8.4 in Docker and checks that Flyway applied the migrations and that the cart table refuses
 * bad data on its own (ADR-0008): one line per customer and product, and a quantity from 1 to 10.
 */
@SpringBootTest
@Testcontainers
class FlywayMigrationTest {

    private static final String C1 = "00000000-0000-4000-8000-000000000001";
    private static final String C2 = "00000000-0000-4000-8000-000000000002";
    private static final String C3 = "00000000-0000-4000-8000-000000000003";

    @Container
    @ServiceConnection
    static MySQLContainer mysql = new MySQLContainer("mysql:8.4");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
        registry.add("catalog.url", () -> "http://localhost:1");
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
    void cartItemsMigrationIsApplied() {
        Integer applied = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE version = '2' AND success = 1", Integer.class);
        assertThat(applied).isEqualTo(1);
    }

    @Test
    void theSameProductCannotBeInACartTwice() {
        insert(C1, 1, 2);
        assertThatThrownBy(() -> insert(C1, 1, 3))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("uq_cart_items_customer_product");
        // Another customer may have the same product, and the same customer another product.
        insert(C2, 1, 1);
        insert(C1, 2, 1);
    }

    @Test
    void databaseRejectsAQuantityOutsideOneToTen() {
        assertThatThrownBy(() -> insert(C3, 1, 0)).isInstanceOf(DataAccessException.class)
                .hasMessageContaining("ck_cart_items_quantity");
        assertThatThrownBy(() -> insert(C3, 2, 11)).isInstanceOf(DataAccessException.class)
                .hasMessageContaining("ck_cart_items_quantity");
        insert(C3, 3, 1);
        insert(C3, 4, 10);
    }

    private void insert(String customerId, long productId, int quantity) {
        jdbcTemplate.update("INSERT INTO cart_items (customer_id, product_id, quantity) VALUES (?, ?, ?)",
                customerId, productId, quantity);
    }
}

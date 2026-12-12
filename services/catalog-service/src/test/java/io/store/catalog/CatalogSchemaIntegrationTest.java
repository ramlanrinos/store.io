package io.store.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

/** Runs the real migrations on MySQL 8.4 and checks the catalog schema and the seed data (ADR-0007). */
@SpringBootTest
@Testcontainers
class CatalogSchemaIntegrationTest {

    @Container
    @ServiceConnection
    static MySQLContainer mysql = new MySQLContainer("mysql:8.4");

    @DynamicPropertySource
    static void keys(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
    }

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void seedHasFiveCategoriesAndOneHundredProducts() {
        assertThat(count("SELECT COUNT(*) FROM categories")).isEqualTo(5);
        assertThat(count("SELECT COUNT(*) FROM products")).isEqualTo(100);
    }

    @Test
    void everyCategoryHasTwentyProducts() {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT category_id, COUNT(*) AS n FROM products GROUP BY category_id");
        assertThat(rows).hasSize(5);
        assertThat(rows).allSatisfy(row -> assertThat(((Number) row.get("n")).intValue()).isEqualTo(20));
    }

    @Test
    void seededProductsAreValid() {
        assertThat(count("SELECT COUNT(*) FROM products WHERE price < 0 OR stock_quantity < 0")).isZero();
        assertThat(count("SELECT COUNT(*) FROM products WHERE active = FALSE")).isZero();
        assertThat(count("SELECT COUNT(*) FROM products WHERE stock_quantity = 0")).isPositive();
        assertThat(count("SELECT COUNT(DISTINCT name) FROM products")).isEqualTo(100);
        assertThat(count("SELECT COUNT(*) FROM products p LEFT JOIN categories c ON c.id = p.category_id "
                + "WHERE c.id IS NULL")).isZero();
    }

    @Test
    void priceKeepsTwoDecimals() {
        String price = jdbc.queryForObject(
                "SELECT CAST(price AS CHAR) FROM products WHERE name = 'Wireless Optical Mouse'", String.class);
        assertThat(price).isEqualTo("1890.00");
    }

    @Test
    void databaseRejectsNegativePrice() {
        assertThatThrownBy(() -> insertProduct(1, "Bad price", "-1.00", 1))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("ck_products_price");
    }

    @Test
    void databaseRejectsNegativeStock() {
        assertThatThrownBy(() -> insertProduct(1, "Bad stock", "10.00", -1))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("ck_products_stock");
    }

    @Test
    void databaseRejectsUnknownCategory() {
        assertThatThrownBy(() -> insertProduct(9999, "No category", "10.00", 1))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void databaseRejectsDuplicateCategorySlug() {
        assertThatThrownBy(() -> jdbc.update("INSERT INTO categories (name, slug) VALUES ('Again', 'books')"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void expectedIndexesExist() {
        List<String> indexes = jdbc.queryForList(
                "SELECT DISTINCT index_name FROM information_schema.statistics "
                        + "WHERE table_schema = DATABASE() AND table_name = 'products'",
                String.class);
        assertThat(indexes).contains(
                "idx_products_active_category_price", "idx_products_active_price", "idx_products_name");
    }

    @Test
    void listQueryUsesTheCategoryPriceIndex() {
        List<Map<String, Object>> plan = jdbc.queryForList(
                "EXPLAIN SELECT id FROM products WHERE active = TRUE AND category_id = 1 ORDER BY price LIMIT 20");
        assertThat(plan.get(0).get("key")).isEqualTo("idx_products_active_category_price");
    }

    private int count(String sql) {
        Integer n = jdbc.queryForObject(sql, Integer.class);
        return n == null ? 0 : n;
    }

    private void insertProduct(long categoryId, String name, String price, int stock) {
        jdbc.update("INSERT INTO products (category_id, name, description, price, stock_quantity) "
                + "VALUES (?, ?, 'test', ?, ?)", categoryId, name, price, stock);
    }
}

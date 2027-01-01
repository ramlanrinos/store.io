package io.store.order.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import com.jayway.jsonpath.JsonPath;

import io.store.order.StubCart;
import io.store.order.StubCatalog;
import io.store.order.StubPayment;
import io.store.order.TestJwtKeys;
import io.store.order.TestTokens;
import io.store.order.order.OrderStatus;

/**
 * The admin dashboard summary (ADR-0010) against a real MySQL 8.4. The summary counts every order, so each test
 * starts by emptying the orders table.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class AdminSummaryIntegrationTest {

    private static final String ORDERS = "/api/v1/orders";
    private static final String SUMMARY = "/api/v1/admin/orders/summary";
    private static final String ADDRESS = """
            {"shipping":{"name":"Nimal Perera","line1":"12 Galle Road","city":"Colombo","phone":"0771234567"}}""";
    private static final StubCart CART = new StubCart();
    private static final StubCatalog CATALOG = new StubCatalog();
    private static final StubPayment PAYMENT = new StubPayment();

    @Container
    @ServiceConnection
    static MySQLContainer mysql = new MySQLContainer("mysql:8.4");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
        registry.add("cart.url", CART::url);
        registry.add("catalog.url", CATALOG::url);
        registry.add("payment.url", PAYMENT::url);
        registry.add("cart.read-timeout", () -> "700ms");
        registry.add("catalog.read-timeout", () -> "700ms");
        registry.add("payment.read-timeout", () -> "700ms");
        registry.add("cart.connect-timeout", () -> "500ms");
        registry.add("catalog.connect-timeout", () -> "500ms");
        registry.add("payment.connect-timeout", () -> "500ms");
    }

    @AfterAll
    static void stopFakes() {
        CART.stop();
        CATALOG.stop();
        PAYMENT.stop();
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    private UUID customer;
    private String token;
    private String admin;

    @BeforeEach
    void emptyShop() {
        jdbc.update("DELETE FROM order_items");
        jdbc.update("DELETE FROM orders");
        jdbc.update("DELETE FROM audit_log");
        CART.reset();
        CATALOG.reset();
        PAYMENT.reset();
        CATALOG.product(1, "Wireless Mouse", "150.50", 20);
        customer = UUID.randomUUID();
        token = TestTokens.bearer("CUSTOMER", customer);
        admin = TestTokens.bearer("ADMIN", UUID.randomUUID());
    }

    // ---- roles ----

    @Test
    void visitorsGet401AndCustomersGet403() throws Exception {
        send("GET", SUMMARY, null).andExpect(status().isUnauthorized());
        send("GET", SUMMARY, token).andExpect(status().isForbidden());
    }

    // ---- empty shop ----

    @Test
    void anEmptyShopGivesZerosNotAnError() throws Exception {
        send("GET", SUMMARY, admin).andExpect(status().isOk())
                .andExpect(jsonPath("$.period").value("ALL"))
                .andExpect(jsonPath("$.from").doesNotExist())
                .andExpect(jsonPath("$.totalOrders").value(0))
                .andExpect(jsonPath("$.revenue.currency").value("LKR"))
                .andExpect(jsonPath("$.revenue.gross").value(0.00))
                .andExpect(jsonPath("$.revenue.refunded").value(0.00))
                .andExpect(jsonPath("$.revenue.net").value(0.00));
        String json = send("GET", SUMMARY, admin).andReturn().getResponse().getContentAsString();
        for (OrderStatus s : OrderStatus.values()) {
            assertThat((Number) JsonPath.read(json, "$.ordersByStatus." + s.name())).isEqualTo(0);
        }
        assertThat(json).contains("\"net\":0.00");
    }

    // ---- counts and revenue ----

    @Test
    void countsEveryStatusAndRevenueIsPaidMinusRefunded() throws Exception {
        order("PAID", "100.00", 1);
        order("PAID", "50.50", 1);
        order("PROCESSING", "200.00", 1);
        order("SHIPPED", "300.00", 1);
        order("DELIVERED", "400.00", 1);
        order("REFUNDED", "1000.00", 1);
        order("REFUNDED", "25.25", 1);
        order("PENDING_PAYMENT", "5000.00", 1);
        order("FAILED", "6000.00", 1);
        order("CANCELLED", "7000.00", 1);
        order("PENDING", "8000.00", 1);

        send("GET", SUMMARY, admin).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalOrders").value(11))
                .andExpect(jsonPath("$.ordersByStatus.PAID").value(2))
                .andExpect(jsonPath("$.ordersByStatus.PROCESSING").value(1))
                .andExpect(jsonPath("$.ordersByStatus.SHIPPED").value(1))
                .andExpect(jsonPath("$.ordersByStatus.DELIVERED").value(1))
                .andExpect(jsonPath("$.ordersByStatus.REFUNDED").value(2))
                .andExpect(jsonPath("$.ordersByStatus.PENDING_PAYMENT").value(1))
                .andExpect(jsonPath("$.ordersByStatus.FAILED").value(1))
                .andExpect(jsonPath("$.ordersByStatus.CANCELLED").value(1))
                .andExpect(jsonPath("$.ordersByStatus.PENDING").value(1))
                // net: 100 + 50.50 + 200 + 300 + 400; refunded: 1000 + 25.25; gross is both
                .andExpect(jsonPath("$.revenue.net").value(1050.50))
                .andExpect(jsonPath("$.revenue.refunded").value(1025.25))
                .andExpect(jsonPath("$.revenue.gross").value(2075.75));
    }

    @Test
    void unpaidStatusesNeverCountAsRevenue() throws Exception {
        for (String s : new String[] { "PENDING", "PENDING_PAYMENT", "FAILED", "CANCELLED" }) {
            order(s, "999.99", 1);
        }

        send("GET", SUMMARY, admin).andExpect(jsonPath("$.totalOrders").value(4))
                .andExpect(jsonPath("$.revenue.gross").value(0.00))
                .andExpect(jsonPath("$.revenue.net").value(0.00));
    }

    @Test
    void moneyIsAddedExactlyWithoutFloatingPointErrors() throws Exception {
        order("PAID", "0.10", 1);
        order("PAID", "0.20", 1);

        String json = send("GET", SUMMARY, admin).andReturn().getResponse().getContentAsString();

        assertThat(json).contains("\"net\":0.30").contains("\"gross\":0.30").contains("\"refunded\":0.00");
    }

    @Test
    void aRealRefundMovesMoneyFromNetToRefunded() throws Exception {
        long id = paidOrder();
        String before = send("GET", SUMMARY, admin).andReturn().getResponse().getContentAsString();
        assertThat((Number) JsonPath.read(before, "$.ordersByStatus.PAID")).isEqualTo(1);
        BigDecimal total = jdbc.queryForObject("SELECT total FROM orders WHERE id = ?", BigDecimal.class, id);

        send("POST", "/api/v1/admin/orders/" + id + "/refund", admin).andExpect(status().isOk());

        send("GET", SUMMARY, admin).andExpect(jsonPath("$.ordersByStatus.PAID").value(0))
                .andExpect(jsonPath("$.ordersByStatus.REFUNDED").value(1))
                .andExpect(jsonPath("$.revenue.net").value(0.00))
                .andExpect(jsonPath("$.revenue.refunded").value(total.doubleValue()))
                .andExpect(jsonPath("$.revenue.gross").value(total.doubleValue()));
    }

    // ---- periods ----

    @Test
    void periodsFilterByTheOrdersCreationDate() throws Exception {
        order("PAID", "100.00", 3);      // 3 days ago
        order("PAID", "200.00", 10);     // 10 days ago
        order("REFUNDED", "50.00", 10);
        order("PAID", "400.00", 40);     // 40 days ago

        send("GET", SUMMARY, admin).andExpect(jsonPath("$.totalOrders").value(4))
                .andExpect(jsonPath("$.revenue.net").value(700.00));
        send("GET", SUMMARY + "?period=ALL", admin).andExpect(jsonPath("$.totalOrders").value(4));
        send("GET", SUMMARY + "?period=LAST_30_DAYS", admin).andExpect(jsonPath("$.period").value("LAST_30_DAYS"))
                .andExpect(jsonPath("$.from").exists())
                .andExpect(jsonPath("$.totalOrders").value(3))
                .andExpect(jsonPath("$.revenue.net").value(300.00))
                .andExpect(jsonPath("$.revenue.refunded").value(50.00));
        send("GET", SUMMARY + "?period=LAST_7_DAYS", admin).andExpect(jsonPath("$.totalOrders").value(1))
                .andExpect(jsonPath("$.ordersByStatus.PAID").value(1))
                .andExpect(jsonPath("$.ordersByStatus.REFUNDED").value(0))
                .andExpect(jsonPath("$.revenue.net").value(100.00))
                .andExpect(jsonPath("$.revenue.refunded").value(0.00));
    }

    @Test
    void anOrderJustInsideAndJustOutsideThePeriodIsHandledCorrectly() throws Exception {
        // the clock is the real one, so use a margin of a few minutes around the 7 day edge
        orderMinutesAgo("PAID", "10.00", 7 * 24 * 60 - 5);
        orderMinutesAgo("PAID", "20.00", 7 * 24 * 60 + 5);

        send("GET", SUMMARY + "?period=LAST_7_DAYS", admin).andExpect(jsonPath("$.totalOrders").value(1))
                .andExpect(jsonPath("$.revenue.net").value(10.00));
    }

    @ParameterizedTest
    @ValueSource(strings = { "YEAR", "last_7_days", "7" })
    void anUnknownPeriodIs400(String period) throws Exception {
        send("GET", SUMMARY + "?period=" + period, admin).andExpect(status().isBadRequest());
    }

    @Test
    void theSummaryDoesNotClashWithTheOrderDetailRoute() throws Exception {
        long id = insertOrder(customer, "PAID");
        send("GET", "/api/v1/admin/orders/" + id, admin).andExpect(status().isOk())
                .andExpect(jsonPath("$.order.id").value(id));
        send("GET", SUMMARY, admin).andExpect(status().isOk()).andExpect(jsonPath("$.totalOrders").value(1));
    }

    @Test
    void anOrderCreatedExactlyAtTheStartOfThePeriodIsIncluded(@Autowired io.store.order.order.OrderRepository orders) {
        long id = insertOrder(customer, "PAID");
        java.time.Instant created = orders.findById(id).orElseThrow().getCreatedAt();

        assertThat(orders.totalsByStatusSince(created)).hasSize(1);
        assertThat(orders.totalsByStatusSince(created.plusNanos(1_000))).isEmpty();
    }

    // ---- the plan ----

    @Test
    void bothSummaryQueriesAreAnsweredFromTheCoveringIndex() {
        // a few thousand rows, so MySQL chooses by cost like it would in real use
        jdbc.update("INSERT /*+ SET_VAR(cte_max_recursion_depth=5000) */ INTO orders (customer_id, status, total, "
                + "shipping_name, shipping_line1, shipping_city, shipping_phone, created_at) WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n "
                + "WHERE i < 3000) SELECT UUID(), ELT(1 + i % 9, 'PENDING', 'PENDING_PAYMENT', 'PAID', 'PROCESSING', "
                + "'SHIPPED', 'DELIVERED', 'FAILED', 'CANCELLED', 'REFUNDED'), 10.00 + i, 'A', 'B', 'C', "
                + "'0771234567', NOW(6) - INTERVAL i MINUTE FROM n");
        jdbc.execute("ANALYZE TABLE orders");

        for (String sql : List.of(
                "EXPLAIN SELECT status, COUNT(*), SUM(total) FROM orders GROUP BY status",
                "EXPLAIN SELECT status, COUNT(*), SUM(total) FROM orders WHERE created_at >= NOW(6) - INTERVAL 7 DAY "
                        + "GROUP BY status")) {
            Map<String, Object> plan = jdbc.queryForList(sql).get(0);
            assertThat(plan.get("key")).as(sql + " -> " + plan).isEqualTo("idx_orders_status_created_total");
            assertThat(String.valueOf(plan.get("Extra"))).as(sql + " -> " + plan).contains("Using index");
        }
    }

    // ---- helpers ----

    @FunctionalInterface
    private interface Call {
        ResultActions run() throws Exception;
    }

    private List<Integer> runAtOnce(int threads, Call call) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CountDownLatch ready = new CountDownLatch(threads);
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    return call.run().andReturn().getResponse().getStatus();
                }));
            }
            assertThat(ready.await(30, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> future : futures) {
                statuses.add(future.get(60, TimeUnit.SECONDS));
            }
            return statuses;
        } finally {
            pool.shutdownNow();
        }
    }

    private ResultActions send(String method, String url, String bearer) throws Exception {
        var request = method.equals("POST") ? post(url) : get(url);
        if (bearer != null) {
            request = request.header(HttpHeaders.AUTHORIZATION, bearer);
        }
        return mockMvc.perform(request);
    }

    private ResultActions adminPost(String url) throws Exception {
        return send("POST", url, admin);
    }

    /** A real order: checkout, then a successful payment. It has a payment in the fake Payment service. */
    private long paidOrder() throws Exception {
        CART.put(customer, 1, 1);
        String body = mockMvc.perform(post(ORDERS).header(HttpHeaders.AUTHORIZATION, token)
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON).content(ADDRESS))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        long id = ((Number) JsonPath.read(body, "$.id")).longValue();
        mockMvc.perform(post(ORDERS + "/" + id + "/pay").header(HttpHeaders.AUTHORIZATION, token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"scenario\":\"SUCCESS\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PAID"));
        return id;
    }

    private String statusOf(long id) {
        return jdbc.queryForObject("SELECT status FROM orders WHERE id = ?", String.class, id);
    }

    private boolean claimed(long id) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT refund_claimed FROM orders WHERE id = ?", Boolean.class, id));
    }

    private long insertOrder(UUID owner, String status) {
        jdbc.update("INSERT INTO orders (customer_id, status, total, shipping_name, shipping_line1, shipping_city, "
                + "shipping_phone) VALUES (?, ?, 10.00, 'A', 'B', 'C', '0771234567')", owner.toString(), status);
        return jdbc.queryForObject("SELECT MAX(id) FROM orders", Long.class);
    }

    private void order(String status, String total, int daysAgo) {
        orderMinutesAgo(status, total, daysAgo * 24 * 60);
    }

    private void orderMinutesAgo(String status, String total, int minutesAgo) {
        jdbc.update("INSERT INTO orders (customer_id, status, total, shipping_name, shipping_line1, shipping_city, "
                + "shipping_phone, created_at) VALUES (?, ?, ?, 'A', 'B', 'C', '0771234567', "
                + "NOW(6) - INTERVAL ? MINUTE)", UUID.randomUUID().toString(), status, total, minutesAgo);
    }
}

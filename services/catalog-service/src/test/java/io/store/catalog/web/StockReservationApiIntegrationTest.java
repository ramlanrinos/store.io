package io.store.catalog.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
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

import io.store.catalog.TestJwtKeys;
import io.store.catalog.TestTokens;

/**
 * The internal stock API against a real MySQL 8.4 (ADR-0008): who may call it, reserve and release, all or nothing,
 * repeat safety, and above all that stock can never go below zero or be sold twice when many buyers arrive at once.
 * Every test creates its own products and uses its own order ids, so tests do not depend on each other.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class StockReservationApiIntegrationTest {

    private static final String RESERVATIONS = "/api/v1/internal/stock/reservations";
    private static final String KEY_HEADER = "X-Internal-Key";

    @Container
    @ServiceConnection
    static MySQLContainer mysql = new MySQLContainer("mysql:8.4");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
        // As many connections as test threads, so the concurrency tests really run side by side.
        registry.add("spring.datasource.hikari.maximum-pool-size", () -> "20");
    }

    private static final AtomicLong NEXT_ORDER = new AtomicLong(1000);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    // ---- reserve ----

    @Test
    void reserveTakesStockAndReturnsNameAndPrice() throws Exception {
        long product = newProduct(10, true);
        long order = NEXT_ORDER.incrementAndGet();

        reserve(order, item(product, 3))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.orderId").value(order))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].productId").value(product))
                .andExpect(jsonPath("$.items[0].name").value("Stock test " + product))
                .andExpect(jsonPath("$.items[0].unitPrice").value(150.50))
                .andExpect(jsonPath("$.items[0].quantity").value(3));

        assertThat(stock(product)).isEqualTo(7);
        assertThat(reservedQuantity(order, product)).isEqualTo(3);
    }

    @Test
    void repeatingTheSameRequestChangesNothing() throws Exception {
        long product = newProduct(10, true);
        long order = NEXT_ORDER.incrementAndGet();

        reserve(order, item(product, 4)).andExpect(status().isCreated());
        reserve(order, item(product, 4))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].quantity").value(4));

        assertThat(stock(product)).isEqualTo(6);
        assertThat(reservationRows(order)).isEqualTo(1);
    }

    @Test
    void theSameOrderWithDifferentItemsIsAConflictAndChangesNothing() throws Exception {
        long product = newProduct(10, true);
        long order = NEXT_ORDER.incrementAndGet();

        reserve(order, item(product, 2)).andExpect(status().isCreated());
        reserve(order, item(product, 5))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.title").value("Reservation conflict"));

        assertThat(stock(product)).isEqualTo(8);
        assertThat(reservedQuantity(order, product)).isEqualTo(2);
    }

    @Test
    void oneShortItemFailsTheWholeReservationAndEveryShortItemIsListed() throws Exception {
        long enough = newProduct(5, true);
        long tooLittle = newProduct(1, true);
        long inactive = newProduct(5, false);
        long unknown = 999_999_999L;
        long order = NEXT_ORDER.incrementAndGet();

        reserve(order, item(enough, 2), item(tooLittle, 2), item(inactive, 1), item(unknown, 1))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.title").value("Insufficient stock"))
                .andExpect(jsonPath("$.errors.length()").value(3))
                .andExpect(jsonPath("$.errors[?(@.productId==" + tooLittle + ")].reason").value("INSUFFICIENT_STOCK"))
                .andExpect(jsonPath("$.errors[?(@.productId==" + tooLittle + ")].available").value(1))
                .andExpect(jsonPath("$.errors[?(@.productId==" + tooLittle + ")].requested").value(2))
                .andExpect(jsonPath("$.errors[?(@.productId==" + inactive + ")].reason").value("INACTIVE"))
                .andExpect(jsonPath("$.errors[?(@.productId==" + unknown + ")].reason").value("NOT_FOUND"));

        // All or nothing: the product that had enough stock was not touched either.
        assertThat(stock(enough)).isEqualTo(5);
        assertThat(stock(tooLittle)).isEqualTo(1);
        assertThat(reservationRows(order)).isZero();
    }

    @Test
    void theLastUnitCannotBeSoldTwice() throws Exception {
        long product = newProduct(1, true);

        reserve(NEXT_ORDER.incrementAndGet(), item(product, 1)).andExpect(status().isCreated());
        reserve(NEXT_ORDER.incrementAndGet(), item(product, 1))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errors[0].available").value(0));

        assertThat(stock(product)).isZero();
    }

    @Test
    void severalProductsAreReservedTogether() throws Exception {
        long first = newProduct(10, true);
        long second = newProduct(10, true);
        long order = NEXT_ORDER.incrementAndGet();

        reserve(order, item(second, 1), item(first, 2))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.items.length()").value(2));

        assertThat(stock(first)).isEqualTo(8);
        assertThat(stock(second)).isEqualTo(9);
    }

    // ---- release ----

    @Test
    void releaseGivesStockBackOnceAndIsSafeToRepeat() throws Exception {
        long product = newProduct(10, true);
        long order = NEXT_ORDER.incrementAndGet();
        reserve(order, item(product, 6)).andExpect(status().isCreated());
        assertThat(stock(product)).isEqualTo(4);

        release(order).andExpect(status().isNoContent());
        assertThat(stock(product)).isEqualTo(10);
        assertThat(reservationRows(order)).isZero();

        release(order).andExpect(status().isNoContent());
        assertThat(stock(product)).isEqualTo(10);
    }

    @Test
    void releasingAnUnknownOrderIsNotAnError() throws Exception {
        release(987_654_321L).andExpect(status().isNoContent());
    }

    @Test
    void stockComesBackEvenIfTheProductWasDeactivatedMeanwhile() throws Exception {
        long product = newProduct(10, true);
        long order = NEXT_ORDER.incrementAndGet();
        reserve(order, item(product, 3)).andExpect(status().isCreated());
        jdbc.update("UPDATE products SET active = FALSE WHERE id = ?", product);

        release(order).andExpect(status().isNoContent());

        assertThat(stock(product)).isEqualTo(10);
    }

    @Test
    void anOrderCanBeReservedAgainAfterItWasReleased() throws Exception {
        long product = newProduct(10, true);
        long order = NEXT_ORDER.incrementAndGet();
        reserve(order, item(product, 2)).andExpect(status().isCreated());
        release(order).andExpect(status().isNoContent());

        reserve(order, item(product, 2)).andExpect(status().isCreated());

        assertThat(stock(product)).isEqualTo(8);
    }

    // ---- who may call it ----

    @Test
    void withoutTheKeyOrWithAWrongKeyTheAnswerIs401() throws Exception {
        long product = newProduct(10, true);
        String body = body(NEXT_ORDER.incrementAndGet(), item(product, 1));

        mockMvc.perform(post(RESERVATIONS).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
        mockMvc.perform(post(RESERVATIONS).header(KEY_HEADER, "not-the-key-not-the-key")
                .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(delete(RESERVATIONS + "/5")).andExpect(status().isUnauthorized());
        mockMvc.perform(delete(RESERVATIONS + "/5").header(KEY_HEADER, "")).andExpect(status().isUnauthorized());

        assertThat(stock(product)).isEqualTo(10);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ADMIN", "CUSTOMER"})
    void aUserTokenIsNotAKeyAndCannotChangeStock(String role) throws Exception {
        long product = newProduct(10, true);

        mockMvc.perform(post(RESERVATIONS).header(HttpHeaders.AUTHORIZATION, TestTokens.bearer(role))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(NEXT_ORDER.incrementAndGet(), item(product, 1))))
                .andExpect(status().isUnauthorized());

        assertThat(stock(product)).isEqualTo(10);
    }

    @Test
    void theUnauthorizedAnswerNeverEchoesTheKey() throws Exception {
        String attempt = "attempt-" + UUID.randomUUID();
        String answer = mockMvc.perform(delete(RESERVATIONS + "/5").header(KEY_HEADER, attempt))
                .andExpect(status().isUnauthorized())
                .andReturn().getResponse().getContentAsString();

        assertThat(answer).doesNotContain(attempt).doesNotContain(TestJwtKeys.INTERNAL_KEY);
    }

    // ---- validation ----

    @ParameterizedTest
    @ValueSource(strings = {
            "{}",
            "{\"orderId\":1}",
            "{\"orderId\":1,\"items\":[]}",
            "{\"orderId\":0,\"items\":[{\"productId\":1,\"quantity\":1}]}",
            "{\"orderId\":-3,\"items\":[{\"productId\":1,\"quantity\":1}]}",
            "{\"orderId\":1,\"items\":[{\"productId\":1,\"quantity\":0}]}",
            "{\"orderId\":1,\"items\":[{\"productId\":1,\"quantity\":-2}]}",
            "{\"orderId\":1,\"items\":[{\"productId\":1}]}",
            "{\"orderId\":1,\"items\":[{\"quantity\":1}]}",
            "{\"orderId\":1,\"items\":[{\"productId\":1,\"quantity\":1},{\"productId\":1,\"quantity\":2}]}",
            "{\"orderId\":\"abc\",\"items\":[{\"productId\":1,\"quantity\":1}]}",
            "not json"})
    void badBodiesAreRejectedWith400(String json) throws Exception {
        mockMvc.perform(post(RESERVATIONS).header(KEY_HEADER, TestJwtKeys.INTERNAL_KEY)
                .contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
    }

    @Test
    void moreThanFiftyItemsAreRejected() throws Exception {
        List<String> items = new ArrayList<>();
        for (int i = 1; i <= 51; i++) {
            items.add(item(i, 1));
        }
        mockMvc.perform(post(RESERVATIONS).header(KEY_HEADER, TestJwtKeys.INTERNAL_KEY)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"orderId\":1,\"items\":[" + String.join(",", items) + "]}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void aNonPositiveOrderIdOnReleaseIsRejected() throws Exception {
        release(0).andExpect(status().isBadRequest());
    }

    // ---- many buyers at once ----

    @Test
    void twentyBuyersFightForFiveUnitsAndExactlyFiveWin() throws Exception {
        long product = newProduct(5, true);

        List<Integer> statuses = runAtOnce(20, i -> reserve(NEXT_ORDER.incrementAndGet(), item(product, 1)));

        assertThat(statuses.stream().filter(s -> s == 201).count()).isEqualTo(5);
        assertThat(statuses.stream().filter(s -> s == 409).count()).isEqualTo(15);
        assertThat(stock(product)).isZero();
        // The reservations agree with the stock: five rows of one unit each.
        assertThat(jdbc.queryForObject(
                "SELECT COALESCE(SUM(quantity), 0) FROM stock_reservations WHERE product_id = ?", Integer.class,
                product)).isEqualTo(5);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stock_reservations WHERE product_id = ?",
                Integer.class, product)).isEqualTo(5);
    }

    @Test
    void ordersThatBuyTheSameProductsInOppositeOrderNeverDeadlock() throws Exception {
        long first = newProduct(100, true);
        long second = newProduct(100, true);

        List<Integer> statuses = runAtOnce(20, i -> i % 2 == 0
                ? reserve(NEXT_ORDER.incrementAndGet(), item(first, 1), item(second, 1))
                : reserve(NEXT_ORDER.incrementAndGet(), item(second, 1), item(first, 1)));

        assertThat(statuses).hasSize(20).allMatch(s -> s == 201);
        assertThat(stock(first)).isEqualTo(80);
        assertThat(stock(second)).isEqualTo(80);
    }

    @Test
    void manyRequestsForTheSameOrderTakeTheStockOnlyOnce() throws Exception {
        long product = newProduct(10, true);
        long order = NEXT_ORDER.incrementAndGet();

        List<Integer> statuses = runAtOnce(8, i -> reserve(order, item(product, 3)));

        assertThat(statuses.stream().filter(s -> s == 201).count()).isEqualTo(1);
        assertThat(statuses).allMatch(s -> s == 201 || s == 200 || s == 409);
        assertThat(stock(product)).isEqualTo(7);
        assertThat(reservationRows(order)).isEqualTo(1);
    }

    @Test
    void manyReleasesOfTheSameOrderGiveTheStockBackOnlyOnce() throws Exception {
        long product = newProduct(10, true);
        long order = NEXT_ORDER.incrementAndGet();
        reserve(order, item(product, 4)).andExpect(status().isCreated());

        List<Integer> statuses = runAtOnce(8, i -> release(order));

        assertThat(statuses).hasSize(8).allMatch(s -> s == 204);
        assertThat(stock(product)).isEqualTo(10);
    }

    // ---- helpers ----

    @FunctionalInterface
    private interface Call {
        ResultActions run(int index) throws Exception;
    }

    /** Starts {@code threads} requests at the same moment and returns every HTTP status. */
    private List<Integer> runAtOnce(int threads, Call call) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CountDownLatch ready = new CountDownLatch(threads);
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                int index = i;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    return call.run(index).andReturn().getResponse().getStatus();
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

    private ResultActions reserve(long orderId, String... items) throws Exception {
        return mockMvc.perform(post(RESERVATIONS).header(KEY_HEADER, TestJwtKeys.INTERNAL_KEY)
                .contentType(MediaType.APPLICATION_JSON).content(body(orderId, items)));
    }

    private ResultActions release(long orderId) throws Exception {
        return mockMvc.perform(delete(RESERVATIONS + "/" + orderId).header(KEY_HEADER, TestJwtKeys.INTERNAL_KEY));
    }

    private static String body(long orderId, String... items) {
        return "{\"orderId\":" + orderId + ",\"items\":[" + String.join(",", items) + "]}";
    }

    private static String item(long productId, int quantity) {
        return "{\"productId\":" + productId + ",\"quantity\":" + quantity + "}";
    }

    /** A product of its own, so tests never share stock. Price is 150.50 LKR. */
    private long newProduct(int stock, boolean active) {
        Long categoryId = jdbc.queryForObject("SELECT MIN(id) FROM categories", Long.class);
        String placeholder = "tmp-" + UUID.randomUUID();
        jdbc.update("INSERT INTO products (category_id, name, description, price, stock_quantity, active) "
                + "VALUES (?, ?, 'Created by a test', 150.50, ?, ?)", categoryId, placeholder, stock, active);
        Long id = jdbc.queryForObject("SELECT id FROM products WHERE name = ?", Long.class, placeholder);
        jdbc.update("UPDATE products SET name = ? WHERE id = ?", "Stock test " + id, id);
        return id;
    }

    private int stock(long productId) {
        return jdbc.queryForObject("SELECT stock_quantity FROM products WHERE id = ?", Integer.class, productId);
    }

    private int reservedQuantity(long orderId, long productId) {
        return jdbc.queryForObject("SELECT quantity FROM stock_reservations WHERE order_id = ? AND product_id = ?",
                Integer.class, orderId, productId);
    }

    private int reservationRows(long orderId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM stock_reservations WHERE order_id = ?", Integer.class,
                orderId);
    }
}

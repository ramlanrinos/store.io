package io.store.order.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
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

import com.jayway.jsonpath.JsonPath;

import io.store.order.StubCart;
import io.store.order.StubCatalog;
import io.store.order.TestJwtKeys;
import io.store.order.TestTokens;

/**
 * Checkout, history, detail and cancel against a real MySQL 8.4 and fake Cart and Catalog servers that keep the
 * real contract. Every test uses its own customer, so tests do not depend on each other.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class OrderApiIntegrationTest {

    private static final String ORDERS = "/api/v1/orders";
    private static final String ADDRESS = """
            {"shipping":{"name":"Nimal Perera","line1":"12 Galle Road","line2":"Flat 3","city":"Colombo",
            "phone":"0771234567"}}""";
    private static final StubCart CART = new StubCart();
    private static final StubCatalog CATALOG = new StubCatalog();

    @Container
    @ServiceConnection
    static MySQLContainer mysql = new MySQLContainer("mysql:8.4");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
        registry.add("cart.url", CART::url);
        registry.add("catalog.url", CATALOG::url);
        registry.add("cart.read-timeout", () -> "700ms");
        registry.add("catalog.read-timeout", () -> "700ms");
        registry.add("cart.connect-timeout", () -> "500ms");
        registry.add("catalog.connect-timeout", () -> "500ms");
    }

    @AfterAll
    static void stopFakes() {
        CART.stop();
        CATALOG.stop();
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    private UUID customer;
    private String token;

    @BeforeEach
    void freshCustomerAndFakes() {
        CART.reset();
        CATALOG.reset();
        CATALOG.product(1, "Wireless Mouse", "150.50", 20)
                .product(2, "USB Cable", "99.99", 5)
                .product(3, "Keyboard", "2500.00", 2);
        customer = UUID.randomUUID();
        token = TestTokens.bearer("CUSTOMER", customer);
    }

    // ---- who may use it ----

    @Test
    void visitorsGet401OnEveryOrderEndpoint() throws Exception {
        mockMvc.perform(post(ORDERS).contentType(MediaType.APPLICATION_JSON).content(ADDRESS))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get(ORDERS)).andExpect(status().isUnauthorized());
        mockMvc.perform(get(ORDERS + "/1")).andExpect(status().isUnauthorized());
        mockMvc.perform(post(ORDERS + "/1/cancel")).andExpect(status().isUnauthorized());
    }

    @Test
    void anAdminGets403OnEveryOrderEndpoint() throws Exception {
        String admin = TestTokens.bearer("ADMIN", UUID.randomUUID());
        mockMvc.perform(post(ORDERS).header(HttpHeaders.AUTHORIZATION, admin)
                .contentType(MediaType.APPLICATION_JSON).content(ADDRESS))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
        mockMvc.perform(get(ORDERS).header(HttpHeaders.AUTHORIZATION, admin)).andExpect(status().isForbidden());
        mockMvc.perform(get(ORDERS + "/1").header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(status().isForbidden());
        mockMvc.perform(post(ORDERS + "/1/cancel").header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(status().isForbidden());
    }

    // ---- checkout: the happy path ----

    @Test
    void checkoutTurnsTheCartIntoAnOrderWaitingForPaymentWithASnapshot() throws Exception {
        CART.put(customer, 1, 2).put(customer, 2, 1);

        // 2 x 150.50 = 301.00, plus 1 x 99.99 = 400.99
        checkout(ADDRESS).andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING_PAYMENT"))
                .andExpect(jsonPath("$.total").value(400.99))
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].productId").value(1))
                .andExpect(jsonPath("$.items[0].name").value("Wireless Mouse"))
                .andExpect(jsonPath("$.items[0].unitPrice").value(150.50))
                .andExpect(jsonPath("$.items[0].quantity").value(2))
                .andExpect(jsonPath("$.items[0].lineTotal").value(301.00))
                .andExpect(jsonPath("$.items[1].lineTotal").value(99.99))
                .andExpect(jsonPath("$.shipping.name").value("Nimal Perera"))
                .andExpect(jsonPath("$.shipping.line2").value("Flat 3"))
                .andExpect(jsonPath("$.shipping.city").value("Colombo"));

        assertThat(CATALOG.stockOf(1)).isEqualTo(18);
        assertThat(CATALOG.stockOf(2)).isEqualTo(4);
        assertThat(CART.isEmpty(customer)).isTrue();
        assertThat(CART.cleared()).containsExactly(customer.toString());
        assertThat(orderRows()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM order_items", Integer.class)).isGreaterThanOrEqualTo(2);
    }

    @Test
    void theItemsComeFromTheCartNotFromTheRequest() throws Exception {
        CART.put(customer, 1, 1);
        String sneaky = ADDRESS.replace("{\"shipping\"", "{\"items\":[{\"productId\":3,\"quantity\":2}],\"shipping\"");

        checkout(sneaky).andExpect(status().isCreated())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].productId").value(1));
        assertThat(CATALOG.stockOf(3)).isEqualTo(2);
    }

    @Test
    void anOldOrderKeepsItsPriceWhenCatalogChangesThePrice() throws Exception {
        CART.put(customer, 1, 2);
        long id = idOf(checkout(ADDRESS).andExpect(status().isCreated()));

        CATALOG.changePrice(1, "999.00");

        show(id).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].unitPrice").value(150.50))
                .andExpect(jsonPath("$.total").value(301.00));
    }

    @Test
    void theSecondLineOfTheAddressIsOptional() throws Exception {
        CART.put(customer, 1, 1);
        String noLine2 = "{\"shipping\":{\"name\":\"A B\",\"line1\":\"1 Main St\",\"city\":\"Kandy\","
                + "\"phone\":\"+94 77 123 4567\"}}";

        checkout(noLine2).andExpect(status().isCreated()).andExpect(jsonPath("$.shipping.line2").doesNotExist());
    }

    // ---- checkout: the rejections ----

    @Test
    void anEmptyCartIsRejectedAndNothingIsStoredOrReserved() throws Exception {
        checkout(ADDRESS).andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.title").value("Cart is empty"));

        assertThat(orderRows()).isZero();
        assertThat(CATALOG.requests()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{}",
            "{\"shipping\":null}",
            "{\"shipping\":{}}",
            "{\"shipping\":\"somewhere\"}",
            "{\"shipping\":{\"name\":\" \",\"line1\":\"1 Main St\",\"city\":\"Kandy\",\"phone\":\"0771234567\"}}",
            "{\"shipping\":{\"name\":\"A\",\"city\":\"Kandy\",\"phone\":\"0771234567\"}}",
            "{\"shipping\":{\"name\":\"A\",\"line1\":\"1 Main St\",\"phone\":\"0771234567\"}}",
            "{\"shipping\":{\"name\":\"A\",\"line1\":\"1 Main St\",\"city\":\"Kandy\"}}",
            "{\"shipping\":{\"name\":\"A\",\"line1\":\"1 Main St\",\"city\":\"Kandy\",\"phone\":\"abc\"}}",
            "{\"shipping\":{\"name\":\"A\",\"line1\":\"1 Main St\",\"city\":\"Kandy\",\"phone\":\"12\"}}",
            "not json"})
    void aBadAddressIsRejectedBeforeAnythingElseHappens(String json) throws Exception {
        CART.put(customer, 1, 1);

        checkout(json).andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));

        assertThat(orderRows()).isZero();
        assertThat(CART.requests()).isZero();
        assertThat(CATALOG.requests()).isZero();
    }

    // ---- checkout: stock and failing neighbours ----

    @Test
    void shortStockGives409ListingTheShortItemsAndStoresACancelledOrder() throws Exception {
        CART.put(customer, 1, 2).put(customer, 3, 5); // only 2 keyboards in stock

        checkout(ADDRESS).andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.title").value("Insufficient stock"))
                .andExpect(jsonPath("$.errors.length()").value(1))
                .andExpect(jsonPath("$.errors[0].productId").value(3))
                .andExpect(jsonPath("$.errors[0].requested").value(5))
                .andExpect(jsonPath("$.errors[0].available").value(2))
                .andExpect(jsonPath("$.errors[0].reason").value("INSUFFICIENT_STOCK"));

        assertThat(CATALOG.stockOf(1)).isEqualTo(20); // nothing was taken, not even the product that was fine
        assertThat(CATALOG.stockOf(3)).isEqualTo(2);
        assertThat(CART.isEmpty(customer)).isFalse();
        assertThat(CART.cleared()).isEmpty();
        assertThat(jdbc.queryForList("SELECT status, total FROM orders WHERE customer_id = ?", customer.toString()))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.get("status")).isEqualTo("CANCELLED");
                    assertThat(row.get("total").toString()).isEqualTo("0.00");
                });
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM order_items i JOIN orders o ON o.id = i.order_id "
                + "WHERE o.customer_id = ?", Integer.class, customer.toString())).isZero();
    }

    @Test
    void aProductThatNoLongerExistsAlsoGives409() throws Exception {
        CART.put(customer, 999, 1);

        checkout(ADDRESS).andExpect(status().isConflict())
                .andExpect(jsonPath("$.errors[0].productId").value(999))
                .andExpect(jsonPath("$.errors[0].reason").value("NOT_FOUND"));
    }

    @Test
    void whenCartAnswersWithAnErrorTheAnswerIs503AndNoOrderIsStored() throws Exception {
        CART.put(customer, 1, 1);
        CART.failWith(500);

        checkout(ADDRESS).andExpect(status().isServiceUnavailable())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.title").value("Cart unavailable"));

        assertThat(orderRows()).isZero();
        assertThat(CATALOG.requests()).isZero();
    }

    @Test
    void whenCartIsTooSlowTheAnswerIs503QuicklyNotAHang() throws Exception {
        CART.put(customer, 1, 1);
        CART.delay(4000);

        long start = System.nanoTime();
        checkout(ADDRESS).andExpect(status().isServiceUnavailable());

        assertThat(TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - start)).isLessThan(3);
        assertThat(orderRows()).isZero();
    }

    @Test
    void whenCatalogFailsTheAnswerIs503TheOrderIsCancelledAndTheCartKept() throws Exception {
        CART.put(customer, 1, 1);
        CATALOG.failWith(500);

        checkout(ADDRESS).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.title").value("Catalog unavailable"));

        assertThat(statuses()).containsExactly("CANCELLED");
        assertThat(CART.isEmpty(customer)).isFalse();
    }

    @Test
    void whenCatalogIsTooSlowTheAnswerIs503Quickly() throws Exception {
        CART.put(customer, 1, 1);
        CATALOG.delay(4000);

        long start = System.nanoTime();
        checkout(ADDRESS).andExpect(status().isServiceUnavailable());

        assertThat(TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - start)).isLessThan(5); // reserve + release
        assertThat(statuses()).containsExactly("CANCELLED");
    }

    @Test
    void ifTheCartCannotBeClearedTheOrderStillStands() throws Exception {
        CART.put(customer, 1, 1);
        CART.failClearWith(500);

        long id = idOf(checkout(ADDRESS).andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING_PAYMENT")));

        assertThat(statuses()).containsExactly("PENDING_PAYMENT");
        assertThat(CATALOG.stockOf(1)).isEqualTo(19);
        show(id).andExpect(status().isOk());
    }

    // ---- reading orders ----

    @Test
    void historyShowsOnlyMyOrdersNewestFirstAndPaged() throws Exception {
        long first = insertOrder(customer, "PENDING_PAYMENT", "10.00");
        long second = insertOrder(customer, "CANCELLED", "0.00");
        long third = insertOrder(customer, "PENDING_PAYMENT", "30.00");
        insertOrder(UUID.randomUUID(), "PENDING_PAYMENT", "99.00"); // someone else's

        mockMvc.perform(get(ORDERS + "?page=0&size=2").header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(2))
                .andExpect(jsonPath("$.content[0].id").value(third))
                .andExpect(jsonPath("$.content[0].total").value(30.00))
                .andExpect(jsonPath("$.content[1].id").value(second))
                .andExpect(jsonPath("$.content[1].status").value("CANCELLED"))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(2))
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.totalPages").value(2));
        mockMvc.perform(get(ORDERS + "?page=1&size=2").header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].id").value(first));
    }

    @Test
    void historyOfACustomerWithNoOrdersIsEmpty() throws Exception {
        mockMvc.perform(get(ORDERS).header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(0))
                .andExpect(jsonPath("$.totalElements").value(0));
    }

    @ParameterizedTest
    @ValueSource(strings = {"page=-1", "size=0", "size=51", "page=abc", "size=x"})
    void badPagingIsRejectedWith400(String query) throws Exception {
        mockMvc.perform(get(ORDERS + "?" + query).header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
    }

    @Test
    void aCustomerCannotReadSomeoneElsesOrder() throws Exception {
        CART.put(customer, 1, 1);
        long id = idOf(checkout(ADDRESS).andExpect(status().isCreated()));
        String stranger = TestTokens.bearer("CUSTOMER", UUID.randomUUID());

        mockMvc.perform(get(ORDERS + "/" + id).header(HttpHeaders.AUTHORIZATION, stranger))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.title").value("Order not found"));
        mockMvc.perform(get(ORDERS + "/987654321").header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isNotFound());
        mockMvc.perform(get(ORDERS + "/not-a-number").header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isBadRequest());
    }

    // ---- cancel ----

    @Test
    void cancelGivesTheStockBackAndWorksOnlyOnce() throws Exception {
        CART.put(customer, 1, 2).put(customer, 2, 1);
        long id = idOf(checkout(ADDRESS).andExpect(status().isCreated()));
        assertThat(CATALOG.stockOf(1)).isEqualTo(18);

        cancel(id, token).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.items.length()").value(2)); // the history keeps the lines

        assertThat(CATALOG.stockOf(1)).isEqualTo(20);
        assertThat(CATALOG.stockOf(2)).isEqualTo(5);
        assertThat(CATALOG.hasReservation(id)).isFalse();
        cancel(id, token).andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.title").value("Order cannot be cancelled"));
        assertThat(CATALOG.stockOf(1)).isEqualTo(20);
    }

    @Test
    void aCustomerCannotCancelSomeoneElsesOrder() throws Exception {
        CART.put(customer, 1, 2);
        long id = idOf(checkout(ADDRESS).andExpect(status().isCreated()));

        cancel(id, TestTokens.bearer("CUSTOMER", UUID.randomUUID())).andExpect(status().isNotFound());

        assertThat(statuses()).containsExactly("PENDING_PAYMENT");
        assertThat(CATALOG.stockOf(1)).isEqualTo(18);
    }

    @Test
    void anOrderThatIsNotConfirmedCannotBeCancelled() throws Exception {
        long pending = insertOrder(customer, "PENDING", "0.00");
        long cancelled = insertOrder(customer, "CANCELLED", "0.00");

        cancel(pending, token).andExpect(status().isConflict());
        cancel(cancelled, token).andExpect(status().isConflict());
        cancel(987654321L, token).andExpect(status().isNotFound());
    }

    @Test
    void ifCatalogFailsAnUnpaidOrderIsStillCancelledAndTheStockWaitsForCleanUp() throws Exception {
        CART.put(customer, 1, 2);
        long id = idOf(checkout(ADDRESS).andExpect(status().isCreated()));
        CATALOG.failWith(500);

        // The status changes first (a payment may be succeeding at this very moment); the stock is given back
        // best effort. A failed release is logged and the stock stays reserved until the clean-up of M7.
        cancel(id, token).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
        CATALOG.failWith(0);

        assertThat(statuses()).containsExactly("CANCELLED");
        assertThat(CATALOG.stockOf(1)).isEqualTo(18);
        cancel(id, token).andExpect(status().isConflict());
    }

    @Test
    void manyCancelsAtTheSameMomentLetExactlyOneSucceed() throws Exception {
        CART.put(customer, 1, 2);
        long id = idOf(checkout(ADDRESS).andExpect(status().isCreated()));

        List<Integer> statuses = runAtOnce(6, () -> cancel(id, token));

        assertThat(statuses.stream().filter(s -> s == 200)).hasSize(1);
        assertThat(statuses.stream().filter(s -> s == 409)).hasSize(5);
        assertThat(CATALOG.stockOf(1)).isEqualTo(20);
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

    private ResultActions checkout(String json) throws Exception {
        return mockMvc.perform(post(ORDERS).header(HttpHeaders.AUTHORIZATION, token)
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private ResultActions show(long id) throws Exception {
        return mockMvc.perform(get(ORDERS + "/" + id).header(HttpHeaders.AUTHORIZATION, token));
    }

    private ResultActions cancel(long id, String bearer) throws Exception {
        return mockMvc.perform(post(ORDERS + "/" + id + "/cancel").header(HttpHeaders.AUTHORIZATION, bearer));
    }

    private static long idOf(ResultActions result) throws Exception {
        Number id = JsonPath.read(result.andReturn().getResponse().getContentAsString(), "$.id");
        return id.longValue();
    }

    private int orderRows() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE customer_id = ?", Integer.class,
                customer.toString());
    }

    private List<String> statuses() {
        return jdbc.queryForList("SELECT status FROM orders WHERE customer_id = ? ORDER BY id", String.class,
                customer.toString());
    }

    private long insertOrder(UUID owner, String status, String total) {
        jdbc.update("INSERT INTO orders (customer_id, status, total, shipping_name, shipping_line1, shipping_city, "
                + "shipping_phone) VALUES (?, ?, ?, 'A', 'B', 'C', '0771234567')", owner.toString(), status, total);
        return jdbc.queryForObject("SELECT MAX(id) FROM orders", Long.class);
    }
}

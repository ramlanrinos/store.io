package io.store.cart.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import io.store.cart.StubCatalog;
import io.store.cart.TestJwtKeys;
import io.store.cart.TestTokens;

/**
 * The customer's cart API against a real MySQL 8.4 and a fake Catalog: adding, changing, removing, the totals,
 * products that disappear, one customer never seeing another's cart, and what happens when Catalog is slow or down.
 * Every test uses its own customer id, so tests do not depend on each other.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class CartApiIntegrationTest {

    private static final String CART = "/api/v1/cart";
    private static final StubCatalog CATALOG = StubCatalog.start();

    @Container
    @ServiceConnection
    static MySQLContainer mysql = new MySQLContainer("mysql:8.4");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
        registry.add("catalog.url", CATALOG::url);
        registry.add("catalog.read-timeout", () -> "700ms");
        registry.add("catalog.connect-timeout", () -> "500ms");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    private UUID customer;
    private String token;

    @BeforeEach
    void freshCustomerAndCatalog() {
        customer = UUID.randomUUID();
        token = TestTokens.bearer("CUSTOMER", customer);
        CATALOG.failWith(0);
        CATALOG.delay(0);
        CATALOG.put(1, "Wireless Mouse", "150.50", 20)
                .put(2, "USB Cable", "99.99", 5)
                .put(3, "Keyboard", "2500.00", 2);
    }

    @AfterEach
    void forgetCatalogProducts() {
        for (long id = 1; id <= 80; id++) {
            CATALOG.remove(id);
        }
    }

    // ---- who may use it ----

    @Test
    void visitorsGet401OnEveryCartEndpoint() throws Exception {
        mockMvc.perform(get(CART)).andExpect(status().isUnauthorized());
        mockMvc.perform(post(CART + "/items").contentType(MediaType.APPLICATION_JSON).content(add(1, 1)))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(put(CART + "/items/1").contentType(MediaType.APPLICATION_JSON).content("{\"quantity\":1}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(delete(CART + "/items/1")).andExpect(status().isUnauthorized());
        mockMvc.perform(delete(CART)).andExpect(status().isUnauthorized());
    }

    @Test
    void anAdminGets403OnEveryCartEndpoint() throws Exception {
        String admin = TestTokens.bearer("ADMIN", UUID.randomUUID());
        mockMvc.perform(get(CART).header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
        mockMvc.perform(post(CART + "/items").header(HttpHeaders.AUTHORIZATION, admin)
                .contentType(MediaType.APPLICATION_JSON).content(add(1, 1)))
                .andExpect(status().isForbidden());
        mockMvc.perform(put(CART + "/items/1").header(HttpHeaders.AUTHORIZATION, admin)
                .contentType(MediaType.APPLICATION_JSON).content("{\"quantity\":1}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete(CART + "/items/1").header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete(CART).header(HttpHeaders.AUTHORIZATION, admin)).andExpect(status().isForbidden());
    }

    // ---- adding ----

    @Test
    void addingAProductPutsItInTheCart() throws Exception {
        addItem(1, 2).andExpect(status().isOk())
                .andExpect(jsonPath("$.productId").value(1))
                .andExpect(jsonPath("$.quantity").value(2));

        assertThat(rows()).isEqualTo(1);
    }

    @Test
    void addingTheSameProductAgainAddsToTheQuantity() throws Exception {
        addItem(1, 2).andExpect(status().isOk());
        addItem(1, 3).andExpect(status().isOk()).andExpect(jsonPath("$.quantity").value(5));

        assertThat(rows()).isEqualTo(1);
    }

    @Test
    void theQuantityIsCappedAtTenNotRejected() throws Exception {
        addItem(1, 8).andExpect(status().isOk());
        addItem(1, 5).andExpect(status().isOk()).andExpect(jsonPath("$.quantity").value(10));
    }

    @Test
    void anUnknownOrNoLongerSoldProductIs404() throws Exception {
        addItem(999, 1)
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.title").value("Product not available"));

        assertThat(rows()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{}",
            "{\"productId\":1}",
            "{\"quantity\":1}",
            "{\"productId\":1,\"quantity\":0}",
            "{\"productId\":1,\"quantity\":11}",
            "{\"productId\":1,\"quantity\":-1}",
            "{\"productId\":0,\"quantity\":1}",
            "{\"productId\":-4,\"quantity\":1}",
            "{\"productId\":\"abc\",\"quantity\":1}",
            "{\"productId\":1,\"quantity\":1.5}",
            "not json"})
    void badBodiesAreRejectedWith400(String json) throws Exception {
        mockMvc.perform(post(CART + "/items").header(HttpHeaders.AUTHORIZATION, token)
                .contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));

        assertThat(rows()).isZero();
    }

    @Test
    void aCartHoldsAtMostFiftyDifferentProducts() throws Exception {
        for (long id = 1; id <= 51; id++) {
            CATALOG.put(id, "Product " + id, "10.00", 100);
        }
        for (long id = 1; id <= 50; id++) {
            addItem(id, 1).andExpect(status().isOk());
        }

        addItem(51, 1).andExpect(status().isConflict()).andExpect(jsonPath("$.title").value("Cart is full"));
        // A product that is already in the cart can still be added to.
        addItem(7, 2).andExpect(status().isOk()).andExpect(jsonPath("$.quantity").value(3));
        assertThat(rows()).isEqualTo(50);
        // And the whole cart still shows (the ids go to Catalog in batches of 50).
        mockMvc.perform(get(CART).header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(50));
    }

    @Test
    void manyAddsAtTheSameMomentNeverCreateTwoLinesOrLoseAnIncrease() throws Exception {
        List<Integer> statuses = runAtOnce(8, i -> addItem(1, 1));

        assertThat(statuses).hasSize(8).allMatch(s -> s == 200);
        assertThat(rows()).isEqualTo(1);
        assertThat(quantityOf(1)).isEqualTo(8);
    }

    // ---- changing and removing ----

    @Test
    void updatingSetsTheQuantity() throws Exception {
        addItem(1, 2).andExpect(status().isOk());

        updateItem(1, "{\"quantity\":7}").andExpect(status().isOk()).andExpect(jsonPath("$.quantity").value(7));
        assertThat(quantityOf(1)).isEqualTo(7);
    }

    @Test
    void updatingAProductThatIsNotInTheCartIs404() throws Exception {
        updateItem(1, "{\"quantity\":2}").andExpect(status().isNotFound())
                .andExpect(jsonPath("$.title").value("Item not in cart"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"quantity\":0}", "{\"quantity\":11}", "{\"quantity\":\"x\"}", "oops"})
    void badQuantitiesOnUpdateAreRejected(String json) throws Exception {
        addItem(1, 2).andExpect(status().isOk());

        updateItem(1, json).andExpect(status().isBadRequest());
        assertThat(quantityOf(1)).isEqualTo(2);
    }

    @Test
    void removingTakesTheProductOutAndRemovingAgainIsFine() throws Exception {
        addItem(1, 2).andExpect(status().isOk());
        addItem(2, 1).andExpect(status().isOk());

        removeItem(1).andExpect(status().isNoContent());
        removeItem(1).andExpect(status().isNoContent());

        assertThat(rows()).isEqualTo(1);
    }

    @Test
    void clearingEmptiesTheCartAndOnlyThisCustomers() throws Exception {
        addItem(1, 2).andExpect(status().isOk());
        UUID other = UUID.randomUUID();
        mockMvc.perform(post(CART + "/items").header(HttpHeaders.AUTHORIZATION, TestTokens.bearer("CUSTOMER", other))
                .contentType(MediaType.APPLICATION_JSON).content(add(1, 1))).andExpect(status().isOk());

        mockMvc.perform(delete(CART).header(HttpHeaders.AUTHORIZATION, token)).andExpect(status().isNoContent());

        assertThat(rows()).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM cart_items WHERE customer_id = ?", Integer.class, other.toString()))
                .isEqualTo(1);
    }

    @Test
    void oneCustomerNeverSeesOrChangesAnothersCart() throws Exception {
        addItem(1, 2).andExpect(status().isOk());
        String stranger = TestTokens.bearer("CUSTOMER", UUID.randomUUID());

        mockMvc.perform(get(CART).header(HttpHeaders.AUTHORIZATION, stranger))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0));
        mockMvc.perform(put(CART + "/items/1").header(HttpHeaders.AUTHORIZATION, stranger)
                .contentType(MediaType.APPLICATION_JSON).content("{\"quantity\":9}"))
                .andExpect(status().isNotFound());
        mockMvc.perform(delete(CART + "/items/1").header(HttpHeaders.AUTHORIZATION, stranger))
                .andExpect(status().isNoContent());

        assertThat(quantityOf(1)).isEqualTo(2);
    }

    // ---- the cart view ----

    @Test
    void anEmptyCartHasNoLinesAndATotalOfZero() throws Exception {
        showCart().andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0))
                .andExpect(jsonPath("$.total").value(0.0))
                .andExpect(jsonPath("$.itemCount").value(0));
    }

    @Test
    void theViewShowsNamesPricesAndExactTotals() throws Exception {
        addItem(1, 3).andExpect(status().isOk());
        addItem(2, 1).andExpect(status().isOk());

        // 3 x 150.50 = 451.50, plus 1 x 99.99 = 551.49
        showCart().andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].productId").value(1))
                .andExpect(jsonPath("$.items[0].name").value("Wireless Mouse"))
                .andExpect(jsonPath("$.items[0].unitPrice").value(150.50))
                .andExpect(jsonPath("$.items[0].quantity").value(3))
                .andExpect(jsonPath("$.items[0].lineTotal").value(451.50))
                .andExpect(jsonPath("$.items[0].available").value(true))
                .andExpect(jsonPath("$.items[1].lineTotal").value(99.99))
                .andExpect(jsonPath("$.total").value(551.49))
                .andExpect(jsonPath("$.itemCount").value(4));
    }

    @Test
    void thePriceIsTheCurrentCatalogPriceNotTheOneFromWhenItWasAdded() throws Exception {
        addItem(1, 2).andExpect(status().isOk());
        CATALOG.put(1, "Wireless Mouse", "175.25", 20);

        showCart().andExpect(jsonPath("$.items[0].unitPrice").value(175.25))
                .andExpect(jsonPath("$.total").value(350.50));
    }

    @Test
    void aProductThatIsNoLongerSoldIsFlaggedAndLeftOutOfTheTotal() throws Exception {
        addItem(1, 2).andExpect(status().isOk());
        addItem(2, 1).andExpect(status().isOk());
        CATALOG.remove(2);

        showCart().andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[1].productId").value(2))
                .andExpect(jsonPath("$.items[1].available").value(false))
                .andExpect(jsonPath("$.items[1].name").value(nullValue()))
                .andExpect(jsonPath("$.items[1].unitPrice").value(nullValue()))
                .andExpect(jsonPath("$.items[1].lineTotal").value(nullValue()))
                .andExpect(jsonPath("$.total").value(301.00))
                .andExpect(jsonPath("$.itemCount").value(2));
    }

    @Test
    void theViewShowsHowMuchStockIsLeftSoThePageCanWarn() throws Exception {
        addItem(3, 4).andExpect(status().isOk()); // only 2 in stock

        showCart().andExpect(jsonPath("$.items[0].quantity").value(4))
                .andExpect(jsonPath("$.items[0].stockQuantity").value(2))
                .andExpect(jsonPath("$.items[0].available").value(true));
    }

    // ---- when Catalog is slow or down ----

    @Test
    void whenCatalogAnswersWithAnErrorTheCartViewIs503() throws Exception {
        addItem(1, 1).andExpect(status().isOk());
        CATALOG.failWith(500);

        showCart().andExpect(status().isServiceUnavailable())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.title").value("Catalog unavailable"));
        addItem(2, 1).andExpect(status().isServiceUnavailable());
    }

    @Test
    void whenCatalogIsTooSlowTheAnswerIs503QuicklyNotAHang() throws Exception {
        addItem(1, 1).andExpect(status().isOk());
        CATALOG.delay(4000);

        long start = System.nanoTime();
        showCart().andExpect(status().isServiceUnavailable());
        long seconds = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - start);

        assertThat(seconds).isLessThan(3); // the read timeout is 700 ms in this test
    }

    @Test
    void changesThatNeedNoCatalogStillWorkWhileCatalogFails() throws Exception {
        addItem(1, 2).andExpect(status().isOk());
        CATALOG.failWith(500);

        updateItem(1, "{\"quantity\":4}").andExpect(status().isOk());
        removeItem(1).andExpect(status().isNoContent());
        mockMvc.perform(delete(CART).header(HttpHeaders.AUTHORIZATION, token)).andExpect(status().isNoContent());
    }

    // ---- helpers ----

    @FunctionalInterface
    private interface Call {
        ResultActions run(int index) throws Exception;
    }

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

    private ResultActions addItem(long productId, int quantity) throws Exception {
        return mockMvc.perform(post(CART + "/items").header(HttpHeaders.AUTHORIZATION, token)
                .contentType(MediaType.APPLICATION_JSON).content(add(productId, quantity)));
    }

    private ResultActions updateItem(long productId, String json) throws Exception {
        return mockMvc.perform(put(CART + "/items/" + productId).header(HttpHeaders.AUTHORIZATION, token)
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private ResultActions removeItem(long productId) throws Exception {
        return mockMvc.perform(delete(CART + "/items/" + productId).header(HttpHeaders.AUTHORIZATION, token));
    }

    private ResultActions showCart() throws Exception {
        MockHttpServletRequestBuilder request = get(CART).header(HttpHeaders.AUTHORIZATION, token);
        return mockMvc.perform(request);
    }

    private static String add(long productId, int quantity) {
        return "{\"productId\":" + productId + ",\"quantity\":" + quantity + "}";
    }

    private int rows() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM cart_items WHERE customer_id = ?", Integer.class, customer.toString());
    }

    private int quantityOf(long productId) {
        return jdbc.queryForObject("SELECT quantity FROM cart_items WHERE customer_id = ? AND product_id = ?",
                Integer.class, customer.toString(), productId);
    }
}

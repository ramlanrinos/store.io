package io.store.order.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.Collections;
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
 * Fulfilment and the admin order API (ADR-0010) against a real MySQL 8.4 and fake Cart, Catalog and Payment servers.
 * Every test uses its own customer, so the lists can be filtered to exactly that customer's orders.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class AdminOrderIntegrationTest {

    private static final String ORDERS = "/api/v1/orders";
    private static final String ADMIN = "/api/v1/admin/orders";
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
    void freshCustomerAndFakes() {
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
    void visitorsGet401AndCustomersGet403OnEveryAdminEndpoint() throws Exception {
        long id = insertOrder(customer, "PAID");
        List<String[]> calls = List.of(new String[] { "GET", ADMIN }, new String[] { "GET", ADMIN + "/" + id },
                new String[] { "POST", ADMIN + "/" + id + "/process" },
                new String[] { "POST", ADMIN + "/" + id + "/ship" },
                new String[] { "POST", ADMIN + "/" + id + "/deliver" });
        for (String[] call : calls) {
            send(call[0], call[1], null).andExpect(status().isUnauthorized());
            send(call[0], call[1], token).andExpect(status().isForbidden());
        }
        assertThat(statusOf(id)).isEqualTo("PAID");
    }

    @Test
    void anAdminTokenCannotUseTheCustomerOrderApi() throws Exception {
        long id = insertOrder(customer, "PAID");

        send("GET", ORDERS, admin).andExpect(status().isForbidden());
        send("GET", ORDERS + "/" + id, admin).andExpect(status().isForbidden());
        send("POST", ORDERS + "/" + id + "/cancel", admin).andExpect(status().isForbidden());
    }

    @Test
    void customersCannotSeeEachOthersOrders() throws Exception {
        long mine = insertOrder(customer, "PAID");
        UUID other = UUID.randomUUID();
        long theirs = insertOrder(other, "PAID");

        send("GET", ORDERS + "/" + theirs, token).andExpect(status().isNotFound());
        send("GET", ORDERS + "/" + mine, TestTokens.bearer("CUSTOMER", other)).andExpect(status().isNotFound());
        send("GET", ORDERS, token).andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(mine));
    }

    // ---- the happy path ----

    @Test
    void aPaidOrderGoesThroughFulfilmentAndTheCustomerSeesEveryState() throws Exception {
        long id = paidOrder();

        adminPost(ADMIN + "/" + id + "/process").andExpect(status().isOk())
                .andExpect(jsonPath("$.order.status").value("PROCESSING"))
                .andExpect(jsonPath("$.customerId").value(customer.toString()))
                .andExpect(jsonPath("$.refundInProgress").value(false));
        send("GET", ORDERS + "/" + id, token).andExpect(jsonPath("$.status").value("PROCESSING"));

        adminPost(ADMIN + "/" + id + "/ship").andExpect(status().isOk())
                .andExpect(jsonPath("$.order.status").value("SHIPPED"));
        send("GET", ORDERS + "/" + id, token).andExpect(jsonPath("$.status").value("SHIPPED"));

        adminPost(ADMIN + "/" + id + "/deliver").andExpect(status().isOk())
                .andExpect(jsonPath("$.order.status").value("DELIVERED"))
                .andExpect(jsonPath("$.order.items.length()").value(1));
        send("GET", ORDERS, token).andExpect(jsonPath("$.content[0].status").value("DELIVERED"));
    }

    // ---- every refused move ----

    @ParameterizedTest
    @EnumSource(OrderStatus.class)
    void processOnlyWorksFromPaid(OrderStatus from) throws Exception {
        assertOnlyWorksFrom("process", OrderStatus.PAID, OrderStatus.PROCESSING, from);
    }

    @ParameterizedTest
    @EnumSource(OrderStatus.class)
    void shipOnlyWorksFromProcessing(OrderStatus from) throws Exception {
        assertOnlyWorksFrom("ship", OrderStatus.PROCESSING, OrderStatus.SHIPPED, from);
    }

    @ParameterizedTest
    @EnumSource(OrderStatus.class)
    void deliverOnlyWorksFromShipped(OrderStatus from) throws Exception {
        assertOnlyWorksFrom("deliver", OrderStatus.SHIPPED, OrderStatus.DELIVERED, from);
    }

    private void assertOnlyWorksFrom(String action, OrderStatus allowedFrom, OrderStatus to, OrderStatus from)
            throws Exception {
        long id = insertOrder(customer, from.name());
        if (from == allowedFrom) {
            adminPost(ADMIN + "/" + id + "/" + action).andExpect(status().isOk());
            assertThat(statusOf(id)).isEqualTo(to.name());
        } else {
            adminPost(ADMIN + "/" + id + "/" + action).andExpect(status().isConflict())
                    .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                    .andExpect(jsonPath("$.title").value("Order cannot move forward"));
            assertThat(statusOf(id)).isEqualTo(from.name());
        }
    }

    @Test
    void aRepeatedActionIsRefusedBecauseTheOrderAlreadyMovedOn() throws Exception {
        long id = insertOrder(customer, "PAID");

        adminPost(ADMIN + "/" + id + "/process").andExpect(status().isOk());
        adminPost(ADMIN + "/" + id + "/process").andExpect(status().isConflict());

        assertThat(statusOf(id)).isEqualTo("PROCESSING");
    }

    @Test
    void anUnknownOrderIs404() throws Exception {
        adminPost(ADMIN + "/999999999/process").andExpect(status().isNotFound());
        adminPost(ADMIN + "/999999999/ship").andExpect(status().isNotFound());
        adminPost(ADMIN + "/999999999/deliver").andExpect(status().isNotFound());
        send("GET", ADMIN + "/999999999", admin).andExpect(status().isNotFound());
        send("GET", ADMIN + "/0", admin).andExpect(status().isBadRequest());
    }

    // ---- two admins at once ----

    @Test
    void twoAdminsShippingAtTheSameMomentOneWinsTheOtherGets409() throws Exception {
        long id = insertOrder(customer, "PROCESSING");

        List<Integer> statuses = runAtOnce(6, () -> adminPost(ADMIN + "/" + id + "/ship"));

        assertThat(statuses).containsExactlyInAnyOrder(200, 409, 409, 409, 409, 409);
        assertThat(statusOf(id)).isEqualTo("SHIPPED");
    }

    // ---- no cancel or refund after shipping ----

    @ParameterizedTest
    @ValueSource(strings = { "SHIPPED", "DELIVERED" })
    void aShippedOrDeliveredOrderCannotBeCancelledOrRefunded(String state) throws Exception {
        long id = paidOrder();
        adminPost(ADMIN + "/" + id + "/process");
        adminPost(ADMIN + "/" + id + "/ship");
        if (state.equals("DELIVERED")) {
            adminPost(ADMIN + "/" + id + "/deliver");
        }
        int stockBefore = CATALOG.stockOf(1);

        send("POST", ORDERS + "/" + id + "/cancel", token).andExpect(status().isConflict())
                .andExpect(jsonPath("$.title").value("Order cannot be cancelled"));

        assertThat(statusOf(id)).isEqualTo(state);
        assertThat(PAYMENT.refundCalls()).isZero();
        assertThat(CATALOG.stockOf(1)).isEqualTo(stockBefore);
    }

    @Test
    void aCustomerCanStillCancelAndRefundAProcessingOrder() throws Exception {
        long id = paidOrder();
        adminPost(ADMIN + "/" + id + "/process");
        assertThat(CATALOG.stockOf(1)).isEqualTo(19);

        send("POST", ORDERS + "/" + id + "/cancel", token).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REFUNDED"));

        assertThat(PAYMENT.byKey("order-" + id + "-attempt-1").status()).isEqualTo("REFUNDED");
        assertThat(CATALOG.stockOf(1)).isEqualTo(20);
        assertThat(PAYMENT.refundCalls()).isEqualTo(1);
    }

    // ---- a refund in progress blocks fulfilment ----

    @Test
    void anOrderWithARefundInProgressCannotMoveForward() throws Exception {
        long paid = insertOrder(customer, "PAID");
        long processing = insertOrder(customer, "PROCESSING");
        jdbc.update("UPDATE orders SET refund_claimed = TRUE WHERE id IN (?, ?)", paid, processing);

        adminPost(ADMIN + "/" + paid + "/process").andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("Order " + paid + " has a refund in progress and cannot move forward."));
        adminPost(ADMIN + "/" + processing + "/ship").andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("Order " + processing + " has a refund in progress and cannot move forward."));

        assertThat(statusOf(paid)).isEqualTo("PAID");
        assertThat(statusOf(processing)).isEqualTo("PROCESSING");
        send("GET", ADMIN + "/" + processing, admin).andExpect(jsonPath("$.refundInProgress").value(true));
    }

    @Test
    void ifTheRefundFailsTheOrderStaysClaimedSoItCannotBeShippedAndTheRetryFinishes() throws Exception {
        long id = paidOrder();
        adminPost(ADMIN + "/" + id + "/process");
        PAYMENT.failWith(500);

        send("POST", ORDERS + "/" + id + "/cancel", token).andExpect(status().isServiceUnavailable());
        PAYMENT.failWith(0);

        assertThat(statusOf(id)).isEqualTo("PROCESSING");
        assertThat(claimed(id)).isTrue();
        adminPost(ADMIN + "/" + id + "/ship").andExpect(status().isConflict());
        assertThat(statusOf(id)).isEqualTo("PROCESSING");

        send("POST", ORDERS + "/" + id + "/cancel", token).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REFUNDED"));
        assertThat(CATALOG.stockOf(1)).isEqualTo(20);
    }

    @Test
    void aCancelAndAShipmentAtTheSameMomentNeverBothHappen() throws Exception {
        for (int round = 0; round < 6; round++) {
            long id = paidOrder();
            adminPost(ADMIN + "/" + id + "/process");
            int refundsBefore = PAYMENT.refundCalls();

            List<Integer> statuses = runAtOnce(2, new Call() {
                private final java.util.concurrent.atomic.AtomicInteger n = new java.util.concurrent.atomic.AtomicInteger();

                @Override
                public ResultActions run() throws Exception {
                    return n.getAndIncrement() == 0 ? adminPost(ADMIN + "/" + id + "/ship")
                            : send("POST", ORDERS + "/" + id + "/cancel", token);
                }
            });

            // Either result is correct, but exactly one of the two may succeed.
            assertThat(statuses).as("round %d", round).containsAnyOf(200).doesNotContain(500);
            assertThat(statuses.stream().filter(s -> s == 200).count()).as("round %d", round).isEqualTo(1);
            String finalStatus = statusOf(id);
            assertThat(finalStatus).isIn("SHIPPED", "REFUNDED");
            if (finalStatus.equals("SHIPPED")) {
                assertThat(PAYMENT.refundCalls()).as("a shipped order was never refunded").isEqualTo(refundsBefore);
            } else {
                assertThat(PAYMENT.byKey("order-" + id + "-attempt-1").status()).isEqualTo("REFUNDED");
            }
        }
    }

    // ---- list and detail ----

    @Test
    void theListIsNewestFirstAndFiltersByStatusAndCustomer() throws Exception {
        UUID other = UUID.randomUUID();
        long a = insertOrder(customer, "PAID");
        long b = insertOrder(customer, "SHIPPED");
        long c = insertOrder(other, "PAID");
        long d = insertOrder(customer, "PAID");

        send("GET", ADMIN + "?customerId=" + customer, admin).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.content[0].id").value(d))
                .andExpect(jsonPath("$.content[1].id").value(b))
                .andExpect(jsonPath("$.content[2].id").value(a))
                .andExpect(jsonPath("$.content[0].customerId").value(customer.toString()));
        send("GET", ADMIN + "?customerId=" + customer + "&status=PAID", admin)
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.content[0].id").value(d)).andExpect(jsonPath("$.content[1].id").value(a));
        send("GET", ADMIN + "?customerId=" + other, admin).andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(c));
        send("GET", ADMIN + "?customerId=" + customer + "&status=DELIVERED", admin)
                .andExpect(jsonPath("$.totalElements").value(0));
        // Without a customer filter it is every order, so it contains all four.
        String all = send("GET", ADMIN + "?size=100", admin).andReturn().getResponse().getContentAsString();
        List<Integer> ids = JsonPath.read(all, "$.content[*].id");
        assertThat(ids).contains((int) a, (int) b, (int) c, (int) d);
        assertThat(ids).isSortedAccordingTo(Collections.reverseOrder());
    }

    @Test
    void theListPagesAndRefusesBadParameters() throws Exception {
        for (int i = 0; i < 5; i++) {
            insertOrder(customer, "PAID");
        }

        send("GET", ADMIN + "?customerId=" + customer + "&size=2&page=0", admin)
                .andExpect(jsonPath("$.content.length()").value(2)).andExpect(jsonPath("$.totalPages").value(3))
                .andExpect(jsonPath("$.totalElements").value(5));
        send("GET", ADMIN + "?customerId=" + customer + "&size=2&page=2", admin)
                .andExpect(jsonPath("$.content.length()").value(1));

        send("GET", ADMIN + "?size=101", admin).andExpect(status().isBadRequest());
        send("GET", ADMIN + "?size=0", admin).andExpect(status().isBadRequest());
        send("GET", ADMIN + "?page=-1", admin).andExpect(status().isBadRequest());
        send("GET", ADMIN + "?status=SENT", admin).andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
        send("GET", ADMIN + "?customerId=not-a-uuid", admin).andExpect(status().isBadRequest());
    }

    @Test
    void theDetailShowsAnyOrderWithItsOwnerAndLines() throws Exception {
        long id = paidOrder();

        send("GET", ADMIN + "/" + id, admin).andExpect(status().isOk())
                .andExpect(jsonPath("$.customerId").value(customer.toString()))
                .andExpect(jsonPath("$.order.id").value(id))
                .andExpect(jsonPath("$.order.status").value("PAID"))
                .andExpect(jsonPath("$.order.items[0].name").value("Wireless Mouse"))
                .andExpect(jsonPath("$.order.shipping.city").value("Colombo"));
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
}

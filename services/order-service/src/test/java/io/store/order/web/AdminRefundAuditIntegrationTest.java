package io.store.order.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mockito;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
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
import io.store.order.audit.AuditLog;
import io.store.order.order.OrderStatus;

/**
 * The admin refund and the Order audit log (ADR-0010) against a real MySQL 8.4 and fake Cart, Catalog and Payment
 * servers. Every test uses its own customer and its own admin id, so entries can be found by actor.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class AdminRefundAuditIntegrationTest {

    private static final String ORDERS = "/api/v1/orders";
    private static final String ADMIN = "/api/v1/admin/orders";
    private static final String AUDIT = "/api/v1/admin/audit";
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

    @Autowired
    private PlatformTransactionManager transactionManager;

    @MockitoSpyBean
    private AuditLog auditLog;

    private UUID adminId;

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
        adminId = UUID.randomUUID();
        admin = TestTokens.bearer("ADMIN", adminId);
    }

    @AfterEach
    void restoreAudit() {
        Mockito.reset(auditLog);
    }

    // ---- roles ----

    @Test
    void visitorsGet401AndCustomersGet403OnTheRefundAndTheLog() throws Exception {
        long id = insertOrder(customer, "PAID");
        for (String[] call : List.of(new String[] { "POST", ADMIN + "/" + id + "/refund" },
                new String[] { "GET", AUDIT })) {
            send(call[0], call[1], null).andExpect(status().isUnauthorized());
            send(call[0], call[1], token).andExpect(status().isForbidden());
        }
        assertThat(statusOf(id)).isEqualTo("PAID");
        assertThat(entriesBy(adminId)).isZero();
    }

    // ---- the refund ----

    @ParameterizedTest
    @ValueSource(strings = { "PAID", "PROCESSING" })
    void anAdminCanRefundAPaidOrAProcessingOrder(String state) throws Exception {
        long id = paidOrder();
        if (state.equals("PROCESSING")) {
            adminPost(ADMIN + "/" + id + "/process");
        }
        assertThat(CATALOG.stockOf(1)).isEqualTo(19);
        long before = entriesBy(adminId);

        adminPost(ADMIN + "/" + id + "/refund").andExpect(status().isOk())
                .andExpect(jsonPath("$.order.status").value("REFUNDED"))
                .andExpect(jsonPath("$.refundInProgress").value(true));

        assertThat(statusOf(id)).isEqualTo("REFUNDED");
        assertThat(PAYMENT.byKey("order-" + id + "-attempt-1").status()).isEqualTo("REFUNDED");
        assertThat(CATALOG.stockOf(1)).isEqualTo(20);
        assertThat(entriesBy(adminId) - before).isEqualTo(1);
        var entry = latestEntry(adminId);
        assertThat(entry.get("action")).isEqualTo("ORDER_REFUNDED");
        assertThat(entry.get("target_type")).isEqualTo("ORDER");
        assertThat(entry.get("target_id")).isEqualTo(String.valueOf(id));
        assertThat(entry.get("actor_id")).isEqualTo(adminId.toString());
        send("GET", ORDERS + "/" + id, token).andExpect(jsonPath("$.status").value("REFUNDED"));
    }

    @ParameterizedTest
    @EnumSource(value = OrderStatus.class, mode = EnumSource.Mode.EXCLUDE, names = { "PAID", "PROCESSING" })
    void everyOtherStateIsRefusedWithNoCallsAndNoEntry(OrderStatus from) throws Exception {
        long id = insertOrder(customer, from.name());

        adminPost(ADMIN + "/" + id + "/refund").andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));

        assertThat(statusOf(id)).isEqualTo(from.name());
        assertThat(claimed(id)).isFalse();
        assertThat(PAYMENT.refundCalls()).isZero();
        assertThat(entriesBy(adminId)).isZero();
    }

    @Test
    void aShippedOrderCannotBeRefundedAndKeepsItsMoney() throws Exception {
        long id = paidOrder();
        adminPost(ADMIN + "/" + id + "/process");
        adminPost(ADMIN + "/" + id + "/ship");
        long before = entriesBy(adminId);

        adminPost(ADMIN + "/" + id + "/refund").andExpect(status().isConflict());

        assertThat(statusOf(id)).isEqualTo("SHIPPED");
        assertThat(PAYMENT.refundCalls()).isZero();
        assertThat(CATALOG.stockOf(1)).isEqualTo(19);
        assertThat(entriesBy(adminId)).isEqualTo(before);
    }

    @Test
    void aSecondRefundRefundsNothingAndWritesNoSecondEntry() throws Exception {
        long id = paidOrder();

        adminPost(ADMIN + "/" + id + "/refund").andExpect(status().isOk());
        adminPost(ADMIN + "/" + id + "/refund").andExpect(status().isConflict());

        assertThat(PAYMENT.refundCalls()).isEqualTo(1);
        assertThat(CATALOG.stockOf(1)).isEqualTo(20);
        assertThat(entriesBy(adminId)).isEqualTo(1);
    }

    @Test
    void twoAdminsRefundingAtTheSameMomentRefundOnce() throws Exception {
        long id = paidOrder();

        List<Integer> statuses = runAtOnce(4, () -> adminPost(ADMIN + "/" + id + "/refund"));

        // One wins. The others are a 409 (already done) or, if they overlapped the winner's refund, may finish the
        // same idempotent refund: what must never happen is a second entry or a second stock release.
        assertThat(statuses).contains(200).doesNotContain(500);
        assertThat(statusOf(id)).isEqualTo("REFUNDED");
        assertThat(CATALOG.stockOf(1)).isEqualTo(20);
        assertThat(entriesFor(id, "ORDER_REFUNDED")).isEqualTo(1);
    }

    @Test
    void ifPaymentIsDownTheOrderStaysClaimedWithNoEntryAndARetryFinishesIt() throws Exception {
        long id = paidOrder();
        PAYMENT.failWith(500);

        adminPost(ADMIN + "/" + id + "/refund").andExpect(status().isServiceUnavailable());
        PAYMENT.failWith(0);

        assertThat(statusOf(id)).isEqualTo("PAID");
        assertThat(claimed(id)).isTrue();
        assertThat(CATALOG.stockOf(1)).isEqualTo(19);
        assertThat(entriesBy(adminId)).isZero();

        adminPost(ADMIN + "/" + id + "/refund").andExpect(status().isOk());
        assertThat(statusOf(id)).isEqualTo("REFUNDED");
        assertThat(CATALOG.stockOf(1)).isEqualTo(20);
        assertThat(entriesBy(adminId)).isEqualTo(1);
    }

    @Test
    void anAdminFinishesARefundThatTheCustomerStartedAndIsTheActor() throws Exception {
        long id = paidOrder();
        PAYMENT.failWith(500);
        send("POST", ORDERS + "/" + id + "/cancel", token).andExpect(status().isServiceUnavailable());
        PAYMENT.failWith(0);

        adminPost(ADMIN + "/" + id + "/refund").andExpect(status().isOk());

        assertThat(latestEntry(adminId).get("action")).isEqualTo("ORDER_REFUNDED");
        assertThat(entriesFor(id, "ORDER_REFUNDED")).isEqualTo(1);
    }

    @Test
    void refundingAnUnknownOrderIs404WithNoEntry() throws Exception {
        adminPost(ADMIN + "/999999999/refund").andExpect(status().isNotFound());
        assertThat(entriesBy(adminId)).isZero();
    }

    @Test
    void theCustomersOwnCancelIsNotLogged() throws Exception {
        long id = paidOrder();
        int before = totalEntries();

        send("POST", ORDERS + "/" + id + "/cancel", token).andExpect(status().isOk());

        assertThat(totalEntries()).isEqualTo(before);
    }

    // ---- entries for fulfilment ----

    @Test
    void everyFulfilmentMoveWritesOneEntryWithTheActorFromTheToken() throws Exception {
        long id = paidOrder();
        UUID second = UUID.randomUUID();
        String secondAdmin = TestTokens.bearer("ADMIN", second);

        adminPost(ADMIN + "/" + id + "/process").andExpect(status().isOk());
        send("POST", ADMIN + "/" + id + "/ship", secondAdmin).andExpect(status().isOk());
        adminPost(ADMIN + "/" + id + "/deliver").andExpect(status().isOk());

        assertThat(entriesFor(id, "ORDER_PROCESSED")).isEqualTo(1);
        assertThat(entriesFor(id, "ORDER_SHIPPED")).isEqualTo(1);
        assertThat(entriesFor(id, "ORDER_DELIVERED")).isEqualTo(1);
        assertThat(entriesBy(adminId)).isEqualTo(2);
        assertThat(entriesBy(second)).isEqualTo(1);
        assertThat(actorOf(id, "ORDER_SHIPPED")).isEqualTo(second.toString());
        assertThat(detailsOf(id, "ORDER_PROCESSED")).isEqualTo("PAID -> PROCESSING");
        assertThat(detailsOf(id, "ORDER_SHIPPED")).isEqualTo("PROCESSING -> SHIPPED");
        assertThat(detailsOf(id, "ORDER_DELIVERED")).isEqualTo("SHIPPED -> DELIVERED");
    }

    @Test
    void aRefusedMoveWritesNoEntry() throws Exception {
        long wrongState = insertOrder(customer, "PAID");
        long claimedOrder = insertOrder(customer, "PAID");
        jdbc.update("UPDATE orders SET refund_claimed = TRUE WHERE id = ?", claimedOrder);

        adminPost(ADMIN + "/" + wrongState + "/ship").andExpect(status().isConflict());
        adminPost(ADMIN + "/" + claimedOrder + "/process").andExpect(status().isConflict());
        adminPost(ADMIN + "/999999999/process").andExpect(status().isNotFound());

        assertThat(entriesBy(adminId)).isZero();
    }

    @Test
    void sixAdminsShippingAtTheSameMomentWriteOneEntry() throws Exception {
        long id = insertOrder(customer, "PROCESSING");

        runAtOnce(6, () -> adminPost(ADMIN + "/" + id + "/ship"));

        assertThat(entriesFor(id, "ORDER_SHIPPED")).isEqualTo(1);
    }

    @Test
    void ifTheEntryCannotBeSavedTheStatusChangeIsRolledBack() throws Exception {
        long id = insertOrder(customer, "PAID");
        // The stubbing call goes through the transactional proxy, so it needs a transaction (MANDATORY) too.
        new TransactionTemplate(transactionManager).executeWithoutResult(s -> doThrow(
                new IllegalStateException("audit down")).when(auditLog).record(any(), any(), any(), any(), any()));

        assertThatThrownBy(() -> adminPost(ADMIN + "/" + id + "/process")).hasRootCauseMessage("audit down");

        assertThat(statusOf(id)).isEqualTo("PAID");
        assertThat(entriesBy(adminId)).isZero();
    }

    @Test
    void ifTheRefundEntryCannotBeSavedTheOrderIsNotMarkedRefunded() throws Exception {
        long id = paidOrder();
        new TransactionTemplate(transactionManager).executeWithoutResult(s -> doThrow(
                new IllegalStateException("audit down")).when(auditLog).record(any(), any(), any(), any(), any()));

        assertThatThrownBy(() -> adminPost(ADMIN + "/" + id + "/refund")).hasRootCauseMessage("audit down");

        assertThat(statusOf(id)).isEqualTo("PAID");
        assertThat(claimed(id)).isTrue();
    }

    @Test
    void anEntryCannotBeWrittenOutsideATransaction() {
        assertThatThrownBy(() -> auditLog.record(adminId, io.store.order.audit.AuditAction.ORDER_SHIPPED, "ORDER", "1", "x"))
                .isInstanceOf(org.springframework.transaction.IllegalTransactionStateException.class);
        assertThat(entriesBy(adminId)).isZero();
    }

    // ---- reading the log ----

    @Test
    void theLogIsNewestFirstAndFiltersByActionAndActor() throws Exception {
        long one = paidOrder();
        adminPost(ADMIN + "/" + one + "/process");
        adminPost(ADMIN + "/" + one + "/ship");
        long two = paidOrder();
        adminPost(ADMIN + "/" + two + "/refund");

        String all = send("GET", AUDIT + "?actor=" + adminId, admin).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.content[0].action").value("ORDER_REFUNDED"))
                .andExpect(jsonPath("$.content[0].targetId").value(String.valueOf(two)))
                .andExpect(jsonPath("$.content[0].actorId").value(adminId.toString()))
                .andExpect(jsonPath("$.content[1].action").value("ORDER_SHIPPED"))
                .andExpect(jsonPath("$.content[2].action").value("ORDER_PROCESSED"))
                .andReturn().getResponse().getContentAsString();
        List<Integer> ids = JsonPath.read(all, "$.content[*].id");
        assertThat(ids).isSortedAccordingTo(java.util.Comparator.reverseOrder());

        send("GET", AUDIT + "?actor=" + adminId + "&action=ORDER_SHIPPED", admin).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].targetId").value(String.valueOf(one)));
        send("GET", AUDIT + "?actor=" + UUID.randomUUID(), admin).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    void theLogPagesAndRefusesBadParameters() throws Exception {
        for (int i = 0; i < 3; i++) {
            adminPost(ADMIN + "/" + insertOrder(customer, "PAID") + "/process");
        }

        send("GET", AUDIT + "?actor=" + adminId + "&size=2&page=1", admin).andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.totalElements").value(3)).andExpect(jsonPath("$.totalPages").value(2));
        send("GET", AUDIT + "?size=101", admin).andExpect(status().isBadRequest());
        send("GET", AUDIT + "?size=0", admin).andExpect(status().isBadRequest());
        send("GET", AUDIT + "?page=-1", admin).andExpect(status().isBadRequest());
        send("GET", AUDIT + "?action=NOPE", admin).andExpect(status().isBadRequest());
        send("GET", AUDIT + "?actor=not-a-uuid", admin).andExpect(status().isBadRequest());
    }

    @Test
    void thereIsNoWayToChangeTheLogThroughTheApi() throws Exception {
        send("POST", AUDIT, admin).andExpect(status().is4xxClientError());
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(AUDIT)
                .header(HttpHeaders.AUTHORIZATION, admin)).andExpect(status().is4xxClientError());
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

    private long entriesBy(UUID actor) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE actor_id = ?", Long.class, actor.toString());
    }

    private int totalEntries() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM audit_log", Integer.class);
    }

    private long entriesFor(long orderId, String action) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE target_type = 'ORDER' AND target_id = ? "
                + "AND action = ?", Long.class, String.valueOf(orderId), action);
    }

    private String actorOf(long orderId, String action) {
        return jdbc.queryForObject("SELECT actor_id FROM audit_log WHERE target_id = ? AND action = ?", String.class,
                String.valueOf(orderId), action);
    }

    private String detailsOf(long orderId, String action) {
        return jdbc.queryForObject("SELECT details FROM audit_log WHERE target_id = ? AND action = ?", String.class,
                String.valueOf(orderId), action);
    }

    private java.util.Map<String, Object> latestEntry(UUID actor) {
        return jdbc.queryForMap("SELECT * FROM audit_log WHERE actor_id = ? ORDER BY id DESC LIMIT 1", actor.toString());
    }
}

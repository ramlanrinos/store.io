package io.store.catalog.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import com.jayway.jsonpath.JsonPath;

import io.store.catalog.TestJwtKeys;
import io.store.catalog.TestTokens;
import io.store.catalog.audit.AuditAction;
import io.store.catalog.audit.AuditLog;

/**
 * The audit log of admin product changes and the low-stock list (ADR-0010) against a real MySQL 8.4. Every test
 * uses its own admin id, so its entries can be found by actor, and its own product names.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class ProductAuditAndLowStockIntegrationTest {

    private static final String PRODUCTS = "/api/v1/admin/products";
    private static final String AUDIT = "/api/v1/admin/audit";
    private static final String LOW = PRODUCTS + "/low-stock";

    @Container
    @ServiceConnection
    static MySQLContainer mysql = new MySQLContainer("mysql:8.4");

    @DynamicPropertySource
    static void keys(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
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
    private String admin;

    @BeforeEach
    void freshAdmin() {
        adminId = UUID.randomUUID();
        admin = TestTokens.bearer("ADMIN", adminId);
    }

    @AfterEach
    void restoreAudit() {
        Mockito.reset(auditLog);
    }

    // ---- roles ----

    @ParameterizedTest
    @ValueSource(strings = { "GET /api/v1/admin/audit", "GET /api/v1/admin/products/low-stock" })
    void visitorsGet401AndCustomersGet403(String route) throws Exception {
        String[] parts = route.split(" ");
        mockMvc.perform(get(parts[1])).andExpect(status().isUnauthorized());
        mockMvc.perform(get(parts[1]).header(HttpHeaders.AUTHORIZATION, TestTokens.bearer("CUSTOMER")))
                .andExpect(status().isForbidden());
    }

    // ---- one entry per action ----

    @Test
    void createWritesOneEntryWithTheActorFromTheToken() throws Exception {
        long id = create("Audit Create Lamp", 1890.00, 12, true);

        assertThat(entriesBy(adminId)).isEqualTo(1);
        Map<String, Object> entry = latestEntry(adminId);
        assertThat(entry.get("action")).isEqualTo("PRODUCT_CREATED");
        assertThat(entry.get("target_type")).isEqualTo("PRODUCT");
        assertThat(entry.get("target_id")).isEqualTo(String.valueOf(id));
        assertThat(entry.get("actor_id")).isEqualTo(adminId.toString());
        assertThat((String) entry.get("details")).contains("Audit Create Lamp").contains("price: 1890.00")
                .contains("stock: 12").contains("active: true");
    }

    @Test
    void updateWritesOneEntryNamingWhatChanged() throws Exception {
        long id = create("Audit Update Kettle", 4500.00, 20, true);

        update(id, "Audit Update Kettle", 5250.50, 7, null).andExpect(status().isOk());

        assertThat(entriesFor(id, "PRODUCT_UPDATED")).isEqualTo(1);
        assertThat(detailsOf(id, "PRODUCT_UPDATED")).isEqualTo("price: 4500.00 -> 5250.50; stock: 20 -> 7");
    }

    @Test
    void deleteAndRestoreWriteOneEntryEach() throws Exception {
        long id = create("Audit Delete Shoes", 12000.00, 5, true);

        removeProduct(id).andExpect(status().isNoContent());
        assertThat(entriesFor(id, "PRODUCT_DELETED")).isEqualTo(1);
        assertThat(detailsOf(id, "PRODUCT_DELETED")).isEqualTo("active: true -> false");

        restoreProduct(id).andExpect(status().isOk());
        assertThat(entriesFor(id, "PRODUCT_RESTORED")).isEqualTo(1);
        assertThat(detailsOf(id, "PRODUCT_RESTORED")).isEqualTo("active: false -> true");
    }

    @Test
    void aPutThatFlipsActiveIsOneUpdateEntry() throws Exception {
        long id = create("Audit Flip Mug", 100.00, 5, true);

        update(id, "Audit Flip Mug", 100.00, 5, false).andExpect(status().isOk());

        assertThat(entriesFor(id, "PRODUCT_UPDATED")).isEqualTo(1);
        assertThat(entriesFor(id, "PRODUCT_DELETED")).isZero();
        assertThat(detailsOf(id, "PRODUCT_UPDATED")).isEqualTo("active: true -> false");
    }

    @Test
    void differentAdminsAreTheirOwnActors() throws Exception {
        UUID second = UUID.randomUUID();
        long id = create("Audit Two Admins Bowl", 300.00, 5, true);

        mockMvc.perform(delete(PRODUCTS + "/" + id).header(HttpHeaders.AUTHORIZATION,
                TestTokens.bearer("ADMIN", second))).andExpect(status().isNoContent());

        assertThat(entriesBy(adminId)).isEqualTo(1);
        assertThat(entriesBy(second)).isEqualTo(1);
        assertThat(latestEntry(second).get("action")).isEqualTo("PRODUCT_DELETED");
    }

    // ---- failed and empty changes write nothing ----

    @Test
    void failedChangesWriteNothing() throws Exception {
        long id = create("Audit Failed Test", 100.00, 5, true);
        long before = entriesBy(adminId);

        create("Audit Bad Price", -1.00, 5, true, false).andExpect(status().isBadRequest());
        mockMvc.perform(post(PRODUCTS).contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, admin)
                .content("{\"categoryId\":9999,\"name\":\"n\",\"description\":\"d\",\"price\":1.00,\"stockQuantity\":1}"))
                .andExpect(status().isBadRequest());
        update(id, "Changed", -1.00, 5, null).andExpect(status().isBadRequest());
        update(999999, "Nothing", 1.00, 1, null).andExpect(status().isNotFound());
        removeProduct(999999).andExpect(status().isNotFound());
        restoreProduct(999999).andExpect(status().isNotFound());

        assertThat(entriesBy(adminId)).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT name FROM products WHERE id = ?", String.class, id))
                .isEqualTo("Audit Failed Test");
    }

    @Test
    void changesThatChangeNothingWriteNothing() throws Exception {
        long id = create("Audit NoOp Vase", 250.00, 9, true);
        long before = entriesBy(adminId);

        update(id, "Audit NoOp Vase", 250.00, 9, null).andExpect(status().isOk());
        update(id, "Audit NoOp Vase", 250.0, 9, true).andExpect(status().isOk());
        restoreProduct(id).andExpect(status().isOk()); // already active
        removeProduct(id).andExpect(status().isNoContent());
        removeProduct(id).andExpect(status().isNoContent()); // already deleted

        assertThat(entriesBy(adminId) - before).isEqualTo(1); // only the first delete
        assertThat(entriesFor(id, "PRODUCT_UPDATED")).isZero();
    }

    // ---- atomic with the change ----

    @Test
    void ifTheEntryCannotBeSavedTheChangeIsRolledBack() throws Exception {
        long id = create("Audit Rollback Clock", 500.00, 4, true);
        failAuditFromNowOn();

        assertThatThrownBy(() -> update(id, "Audit Rollback Clock", 600.00, 4, null))
                .hasRootCauseMessage("audit down");
        assertThatThrownBy(() -> removeProduct(id)).hasRootCauseMessage("audit down");
        assertThatThrownBy(() -> create("Audit Rollback New", 1.00, 1, true)).hasRootCauseMessage("audit down");

        assertThat(jdbc.queryForObject("SELECT price FROM products WHERE id = ?", java.math.BigDecimal.class, id))
                .isEqualByComparingTo("500.00");
        assertThat(jdbc.queryForObject("SELECT active FROM products WHERE id = ?", Boolean.class, id)).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM products WHERE name = 'Audit Rollback New'",
                Integer.class)).isZero();
    }

    @Test
    void ifTheRestoreEntryCannotBeSavedTheProductStaysDeleted() throws Exception {
        long id = create("Audit Rollback Restore", 500.00, 4, false);
        failAuditFromNowOn();

        assertThatThrownBy(() -> restoreProduct(id)).hasRootCauseMessage("audit down");

        assertThat(jdbc.queryForObject("SELECT active FROM products WHERE id = ?", Boolean.class, id)).isFalse();
    }

    @Test
    void anEntryCannotBeWrittenOutsideATransaction() {
        assertThatThrownBy(() -> auditLog.record(adminId, AuditAction.PRODUCT_DELETED, "PRODUCT", "1", "x"))
                .isInstanceOf(org.springframework.transaction.IllegalTransactionStateException.class);
        assertThat(entriesBy(adminId)).isZero();
    }

    @Test
    void stockTakenByAReservationIsNotLogged() throws Exception {
        long id = create("Audit Reserve Lamp", 100.00, 10, true);
        int before = totalEntries();

        jdbc.update("UPDATE products SET stock_quantity = stock_quantity - 1 WHERE id = ?", id);

        assertThat(totalEntries()).isEqualTo(before);
    }

    // ---- reading the log ----

    @Test
    void theLogIsNewestFirstAndFiltersByActionAndActor() throws Exception {
        long id = create("Audit Read Chair", 900.00, 3, true);
        update(id, "Audit Read Chair", 950.00, 3, null);
        removeProduct(id);

        String all = mockMvc.perform(get(AUDIT).param("actor", adminId.toString())
                .header(HttpHeaders.AUTHORIZATION, admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.content[0].action").value("PRODUCT_DELETED"))
                .andExpect(jsonPath("$.content[0].targetId").value(String.valueOf(id)))
                .andExpect(jsonPath("$.content[0].actorId").value(adminId.toString()))
                .andExpect(jsonPath("$.content[1].action").value("PRODUCT_UPDATED"))
                .andExpect(jsonPath("$.content[2].action").value("PRODUCT_CREATED"))
                .andReturn().getResponse().getContentAsString();
        List<Integer> ids = JsonPath.read(all, "$.content[*].id");
        assertThat(ids).isSortedAccordingTo(Comparator.reverseOrder());

        mockMvc.perform(get(AUDIT).param("actor", adminId.toString()).param("action", "PRODUCT_UPDATED")
                .header(HttpHeaders.AUTHORIZATION, admin)).andExpect(jsonPath("$.totalElements").value(1));
        mockMvc.perform(get(AUDIT).param("actor", UUID.randomUUID().toString())
                .header(HttpHeaders.AUTHORIZATION, admin)).andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    void theLogPagesAndRefusesBadParameters() throws Exception {
        for (int i = 0; i < 3; i++) {
            create("Audit Page Item " + i, 10.00, 1, true);
        }

        mockMvc.perform(get(AUDIT).param("actor", adminId.toString()).param("size", "2").param("page", "1")
                .header(HttpHeaders.AUTHORIZATION, admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.totalElements").value(3)).andExpect(jsonPath("$.totalPages").value(2));
        for (String[] bad : new String[][] { { "size", "101" }, { "size", "0" }, { "page", "-1" },
                { "action", "NOPE" }, { "actor", "not-a-uuid" } }) {
            mockMvc.perform(get(AUDIT).param(bad[0], bad[1]).header(HttpHeaders.AUTHORIZATION, admin))
                    .andExpect(status().isBadRequest());
        }
    }

    @Test
    void thereIsNoWayToChangeTheLogThroughTheApi() throws Exception {
        mockMvc.perform(post(AUDIT).header(HttpHeaders.AUTHORIZATION, admin)).andExpect(status().is4xxClientError());
        mockMvc.perform(delete(AUDIT).header(HttpHeaders.AUTHORIZATION, admin)).andExpect(status().is4xxClientError());
    }

    // ---- low stock ----

    @Test
    void lowStockListsActiveProductsAtOrBelowTheThresholdLowestFirst() throws Exception {
        long zero = create("Low Stock Zero", 10.00, 0, true);
        long two = create("Low Stock Two", 10.00, 2, true);
        long five = create("Low Stock Five", 10.00, 5, true);
        long six = create("Low Stock Six", 10.00, 6, true);
        long deleted = create("Low Stock Deleted", 10.00, 1, true);
        removeProduct(deleted);

        // default threshold is 5: exactly 5 is included, 6 is not, deleted is never listed
        List<Integer> ids = lowIds(null);
        assertThat(ids).contains((int) zero, (int) two, (int) five).doesNotContain((int) six, (int) deleted);
        assertThat(ids).isEqualTo(expectedLowIds(5));
        assertThat(ids.indexOf((int) zero)).isLessThan(ids.indexOf((int) two));
        assertThat(ids.indexOf((int) two)).isLessThan(ids.indexOf((int) five));

        assertThat(lowIds("2")).contains((int) zero, (int) two).doesNotContain((int) five);
        assertThat(lowIds("0")).contains((int) zero).doesNotContain((int) two);
        assertThat(lowIds("6")).contains((int) six);
    }

    @Test
    void lowStockPagesAndShowsTheProductFields() throws Exception {
        create("Low Page A", 10.00, 0, true);
        create("Low Page B", 10.00, 0, true);

        mockMvc.perform(get(LOW).param("size", "1").param("page", "0").header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].stockQuantity").value(0))
                .andExpect(jsonPath("$.content[0].categoryName").exists())
                .andExpect(jsonPath("$.size").value(1));
        mockMvc.perform(get(LOW).param("size", "500").header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$.size").value(50));
    }

    @ParameterizedTest
    @ValueSource(strings = { "-1", "abc", "1.5" })
    void aBadThresholdIs400(String threshold) throws Exception {
        mockMvc.perform(get(LOW).param("threshold", threshold).header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(status().isBadRequest());
    }

    @Test
    void aHugeThresholdIsCappedAt1000() throws Exception {
        create("Low Cap Within", 10.00, 1000, true);
        create("Low Cap Above", 10.00, 1001, true);
        long upToCap = jdbc.queryForObject(
                "SELECT COUNT(*) FROM products WHERE active = TRUE AND stock_quantity <= 1000", Long.class);
        long everyActive = jdbc.queryForObject("SELECT COUNT(*) FROM products WHERE active = TRUE", Long.class);
        assertThat(everyActive).isGreaterThan(upToCap); // the product with 1001 must not be listed

        mockMvc.perform(get(LOW).param("threshold", "999999999").header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(upToCap));
        mockMvc.perform(get(LOW).param("threshold", "1000").header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(jsonPath("$.totalElements").value(upToCap));
    }

    // ---- helpers ----

    private void failAuditFromNowOn() {
        // The stubbing call goes through the transactional proxy, so it needs a transaction (MANDATORY) too.
        new TransactionTemplate(transactionManager).executeWithoutResult(s -> doThrow(
                new IllegalStateException("audit down")).when(auditLog).record(any(), any(), any(), any(), any()));
    }

    private List<Integer> lowIds(String threshold) throws Exception {
        var request = get(LOW).param("size", "50").header(HttpHeaders.AUTHORIZATION, admin);
        if (threshold != null) {
            request = request.param("threshold", threshold);
        }
        String body = mockMvc.perform(request).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString();
        return JsonPath.read(body, "$.content[*].id");
    }

    /** The same list asked of the database directly (first 50), so the test does not depend on the seed data. */
    private List<Integer> expectedLowIds(int threshold) {
        return jdbc.queryForList("SELECT id FROM products WHERE active = TRUE AND stock_quantity <= ? "
                + "ORDER BY stock_quantity ASC, id ASC LIMIT 50", Integer.class, threshold);
    }

    private long create(String name, double price, int stock, boolean active) throws Exception {
        String json = create(name, price, stock, active, true).andExpect(status().isCreated()).andReturn()
                .getResponse().getContentAsString();
        return ((Number) JsonPath.read(json, "$.id")).longValue();
    }

    private ResultActions create(String name, double price, int stock, boolean active, boolean unused)
            throws Exception {
        return mockMvc.perform(post(PRODUCTS).contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, admin).content(json(name, price, stock, active)));
    }

    private ResultActions update(long id, String name, double price, int stock, Boolean active) throws Exception {
        return mockMvc.perform(put(PRODUCTS + "/" + id).contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, admin)
                .content(json(name, price, stock, active)));
    }

    private ResultActions removeProduct(long id) throws Exception {
        return mockMvc.perform(delete(PRODUCTS + "/" + id).header(HttpHeaders.AUTHORIZATION, admin));
    }

    private ResultActions restoreProduct(long id) throws Exception {
        return mockMvc.perform(post(PRODUCTS + "/" + id + "/restore").header(HttpHeaders.AUTHORIZATION, admin));
    }

    private static String json(String name, double price, int stock, Boolean active) {
        return "{\"categoryId\":1,\"name\":\"" + name + "\",\"description\":\"Test description.\",\"price\":"
                + String.format(java.util.Locale.ROOT, "%.2f", price) + ",\"stockQuantity\":" + stock
                + (active == null ? "" : ",\"active\":" + active) + "}";
    }

    private long entriesBy(UUID actor) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE actor_id = ?", Long.class, actor.toString());
    }

    private int totalEntries() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM audit_log", Integer.class);
    }

    private long entriesFor(long productId, String action) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE target_type = 'PRODUCT' "
                + "AND target_id = ? AND action = ?", Long.class, String.valueOf(productId), action);
    }

    private String detailsOf(long productId, String action) {
        return jdbc.queryForObject("SELECT details FROM audit_log WHERE target_id = ? AND action = ?", String.class,
                String.valueOf(productId), action);
    }

    private Map<String, Object> latestEntry(UUID actor) {
        return jdbc.queryForMap("SELECT * FROM audit_log WHERE actor_id = ? ORDER BY id DESC LIMIT 1",
                actor.toString());
    }
}

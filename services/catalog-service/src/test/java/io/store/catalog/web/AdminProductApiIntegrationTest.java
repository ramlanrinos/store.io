package io.store.catalog.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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

import io.store.catalog.TestJwtKeys;
import io.store.catalog.TestTokens;

/**
 * The admin product API against a real MySQL 8.4: who may call it, validation, create / update / soft delete,
 * and that an admin's change is visible on the public API. Every test creates its own product with a unique name,
 * so the tests do not depend on each other or on the order they run in.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class AdminProductApiIntegrationTest {

    private static final String ADMIN = "/api/v1/admin/products";
    private static final String PUBLIC = "/api/v1/products";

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

    // ---- who may call it ----

    @ParameterizedTest
    @ValueSource(strings = { "GET /api/v1/admin/products", "GET /api/v1/admin/products/1",
            "POST /api/v1/admin/products", "PUT /api/v1/admin/products/1", "DELETE /api/v1/admin/products/1",
            "POST /api/v1/admin/products/1/restore" })
    void everyAdminRouteRejectsNoTokenAndCustomers(String route) throws Exception {
        String[] parts = route.split(" ");
        mockMvc.perform(request(parts[0], parts[1]).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(request(parts[0], parts[1]).contentType(MediaType.APPLICATION_JSON).content("{}")
                .header(HttpHeaders.AUTHORIZATION, TestTokens.bearer("CUSTOMER")))
                .andExpect(status().isForbidden());
    }

    // ---- create ----

    @Test
    void createReturns201WithLocationAndTheProductAppearsOnThePublicApi() throws Exception {
        String name = "Create Test Lamp";
        ResultActions created = create(body(name, 1890.00));
        String json = created.andExpect(status().isCreated())
                .andExpect(header().exists(HttpHeaders.LOCATION))
                .andExpect(jsonPath("$.name").value(name))
                .andExpect(jsonPath("$.categoryName").value("Electronics"))
                .andExpect(jsonPath("$.active").value(true))
                .andReturn().getResponse().getContentAsString();
        long id = ((Number) JsonPath.read(json, "$.id")).longValue();
        assertThat(json).contains("\"price\":1890.00");

        mockMvc.perform(get(PUBLIC + "/" + id)).andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value(name))
                .andExpect(jsonPath("$.active").doesNotExist());
        mockMvc.perform(get(PUBLIC).param("q", name)).andExpect(jsonPath("$.totalElements").value(1));
    }

    @Test
    void createTrimsTextAndTurnsABlankImageUrlIntoNull() throws Exception {
        long id = createdId(create("""
                {"categoryId":1,"name":"  Trim Test Cable  ","description":"  Braided.  ","price":99.5,
                 "stockQuantity":3,"imageUrl":""}"""));
        assertThat(jdbc.queryForObject("SELECT name FROM products WHERE id = ?", String.class, id))
                .isEqualTo("Trim Test Cable");
        assertThat(jdbc.queryForObject("SELECT description FROM products WHERE id = ?", String.class, id))
                .isEqualTo("Braided.");
        assertThat(jdbc.queryForObject("SELECT image_url FROM products WHERE id = ?", String.class, id)).isNull();
    }

    @Test
    void createCanStartInactive() throws Exception {
        long id = createdId(create(body("Inactive Start Test", 10.00, "\"active\":false")));
        mockMvc.perform(get(PUBLIC + "/" + id)).andExpect(status().isNotFound());
        mockMvc.perform(get(ADMIN + "/" + id).header(HttpHeaders.AUTHORIZATION, TestTokens.bearer("ADMIN")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.active").value(false));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            // missing or blank name
            "{\"categoryId\":1,\"description\":\"d\",\"price\":1.00,\"stockQuantity\":1}",
            "{\"categoryId\":1,\"name\":\"  \",\"description\":\"d\",\"price\":1.00,\"stockQuantity\":1}",
            // price: negative, three decimals, too many digits, missing
            "{\"categoryId\":1,\"name\":\"n\",\"description\":\"d\",\"price\":-1,\"stockQuantity\":1}",
            "{\"categoryId\":1,\"name\":\"n\",\"description\":\"d\",\"price\":1.005,\"stockQuantity\":1}",
            "{\"categoryId\":1,\"name\":\"n\",\"description\":\"d\",\"price\":12345678901.00,\"stockQuantity\":1}",
            "{\"categoryId\":1,\"name\":\"n\",\"description\":\"d\",\"stockQuantity\":1}",
            // stock: negative or missing
            "{\"categoryId\":1,\"name\":\"n\",\"description\":\"d\",\"price\":1.00,\"stockQuantity\":-1}",
            "{\"categoryId\":1,\"name\":\"n\",\"description\":\"d\",\"price\":1.00}",
            // category missing
            "{\"name\":\"n\",\"description\":\"d\",\"price\":1.00,\"stockQuantity\":1}",
            // image url with a dangerous or unsupported scheme
            "{\"categoryId\":1,\"name\":\"n\",\"description\":\"d\",\"price\":1.00,\"stockQuantity\":1,\"imageUrl\":\"javascript:alert(1)\"}",
            "{\"categoryId\":1,\"name\":\"n\",\"description\":\"d\",\"price\":1.00,\"stockQuantity\":1,\"imageUrl\":\"data:text/html,x\"}",
            // not JSON, or a price that is text
            "not json",
            "{\"categoryId\":1,\"name\":\"n\",\"description\":\"d\",\"price\":\"cheap\",\"stockQuantity\":1}" })
    void invalidBodiesAreRejectedWith400ProblemJson(String json) throws Exception {
        create(json).andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.title").value("Invalid request"));
    }

    @Test
    void validationErrorsNameTheFieldAndNeverEchoTheValue() throws Exception {
        create("{\"categoryId\":1,\"name\":\"n\",\"description\":\"d\",\"price\":-5,\"stockQuantity\":1}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("price"))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("-5"))));
    }

    @Test
    void nameLongerThan160CharactersIsRejected() throws Exception {
        create(body("x".repeat(161), 1.00)).andExpect(status().isBadRequest());
        create(body("y".repeat(160), 1.00)).andExpect(status().isCreated());
    }

    @Test
    void unknownCategoryIs400() throws Exception {
        create("{\"categoryId\":9999,\"name\":\"n\",\"description\":\"d\",\"price\":1.00,\"stockQuantity\":1}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Category 9999 does not exist."));
    }

    // ---- update ----

    @Test
    void updateChangesTheFieldsAndIsVisibleOnThePublicApi() throws Exception {
        long id = createdId(create(body("Update Test Kettle", 4500.00)));
        String before = jdbc.queryForObject("SELECT updated_at FROM products WHERE id = ?", String.class, id);

        mockMvc.perform(put(ADMIN + "/" + id).contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, TestTokens.bearer("ADMIN"))
                .content("""
                        {"categoryId":3,"name":"Update Test Kettle Pro","description":"New text.","price":5250.50,
                         "stockQuantity":7,"imageUrl":"https://example.com/kettle.png"}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Update Test Kettle Pro"))
                .andExpect(jsonPath("$.categoryName").value("Home & Kitchen"))
                .andExpect(jsonPath("$.stockQuantity").value(7))
                .andExpect(jsonPath("$.imageUrl").value("https://example.com/kettle.png"))
                .andExpect(jsonPath("$.active").value(true)); // omitted "active" keeps the current value

        mockMvc.perform(get(PUBLIC + "/" + id)).andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Update Test Kettle Pro"))
                .andExpect(jsonPath("$.price").value(5250.5));
        mockMvc.perform(get(PUBLIC).param("q", "Update Test Kettle Pro")).andExpect(jsonPath("$.totalElements").value(1));
        assertThat(jdbc.queryForObject("SELECT updated_at FROM products WHERE id = ?", String.class, id))
                .isNotEqualTo(before);
    }

    @Test
    void updateWithInvalidBodyChangesNothing() throws Exception {
        long id = createdId(create(body("Update Invalid Test", 100.00)));
        mockMvc.perform(put(ADMIN + "/" + id).contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, TestTokens.bearer("ADMIN"))
                .content(body("Changed Name", -1.00)))
                .andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("SELECT name FROM products WHERE id = ?", String.class, id))
                .isEqualTo("Update Invalid Test");
    }

    @Test
    void updateOfAnUnknownProductIs404() throws Exception {
        mockMvc.perform(put(ADMIN + "/999999").contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, TestTokens.bearer("ADMIN"))
                .content(body("Nothing", 1.00)))
                .andExpect(status().isNotFound());
    }

    // ---- soft delete and restore ----

    @Test
    void deleteHidesTheProductFromThePublicApiButKeepsTheRow() throws Exception {
        String name = "Delete Test Backpack";
        long id = createdId(create(body(name, 7000.00)));
        mockMvc.perform(get(PUBLIC).param("q", name)).andExpect(jsonPath("$.totalElements").value(1));

        mockMvc.perform(delete(ADMIN + "/" + id).header(HttpHeaders.AUTHORIZATION, TestTokens.bearer("ADMIN")))
                .andExpect(status().isNoContent());

        mockMvc.perform(get(PUBLIC + "/" + id)).andExpect(status().isNotFound());
        mockMvc.perform(get(PUBLIC).param("q", name)).andExpect(jsonPath("$.totalElements").value(0));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM products WHERE id = ?", Integer.class, id)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT active FROM products WHERE id = ?", Boolean.class, id)).isFalse();

        // still visible to admins
        mockMvc.perform(get(ADMIN + "/" + id).header(HttpHeaders.AUTHORIZATION, TestTokens.bearer("ADMIN")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.active").value(false));
    }

    @Test
    void deletingTwiceIsNotAnError() throws Exception {
        long id = createdId(create(body("Delete Twice Test", 10.00)));
        for (int i = 0; i < 2; i++) {
            mockMvc.perform(delete(ADMIN + "/" + id).header(HttpHeaders.AUTHORIZATION, TestTokens.bearer("ADMIN")))
                    .andExpect(status().isNoContent());
        }
    }

    @Test
    void deleteOfAnUnknownProductIs404() throws Exception {
        mockMvc.perform(delete(ADMIN + "/999999").header(HttpHeaders.AUTHORIZATION, TestTokens.bearer("ADMIN")))
                .andExpect(status().isNotFound());
    }

    @Test
    void restoreBringsTheProductBack() throws Exception {
        long id = createdId(create(body("Restore Test Shoes", 12000.00)));
        mockMvc.perform(delete(ADMIN + "/" + id).header(HttpHeaders.AUTHORIZATION, TestTokens.bearer("ADMIN")))
                .andExpect(status().isNoContent());
        mockMvc.perform(post(ADMIN + "/" + id + "/restore")
                .header(HttpHeaders.AUTHORIZATION, TestTokens.bearer("ADMIN")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.active").value(true));
        mockMvc.perform(get(PUBLIC + "/" + id)).andExpect(status().isOk());
    }

    // ---- admin list ----

    @Test
    void adminListIncludesInactiveProductsAndCanFilterByActive() throws Exception {
        String name = "Admin List Test Mug";
        long active = createdId(create(body(name + " A", 100.00)));
        long inactive = createdId(create(body(name + " B", 100.00, "\"active\":false")));

        // the public list shows only the active one
        mockMvc.perform(get(PUBLIC).param("q", name)).andExpect(jsonPath("$.totalElements").value(1));

        adminGet(ADMIN, "q", name).andExpect(jsonPath("$.totalElements").value(2));
        adminGet(ADMIN, "q", name, "active", "true").andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(active));
        adminGet(ADMIN, "q", name, "active", "false").andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(inactive))
                .andExpect(jsonPath("$.content[0].active").value(false));
    }

    @Test
    void adminListIsAlwaysAPageAndCapsTheSize() throws Exception {
        adminGet(ADMIN, "size", "1000")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.size").value(50))
                .andExpect(jsonPath("$.content.length()").value(50))
                .andExpect(jsonPath("$.totalPages").isNumber());
        adminGet(ADMIN, "sort", "password,asc").andExpect(status().isBadRequest());
    }

    @Test
    void adminDetailOfAnUnknownProductIs404() throws Exception {
        adminGet(ADMIN + "/999999").andExpect(status().isNotFound());
    }

    // ---- helpers ----

    private ResultActions create(String json) throws Exception {
        return mockMvc.perform(post(ADMIN).contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, TestTokens.bearer("ADMIN")).content(json));
    }

    private long createdId(ResultActions created) throws Exception {
        String json = created.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(json, "$.id")).longValue();
    }

    private ResultActions adminGet(String path, String... params) throws Exception {
        var request = get(path).header(HttpHeaders.AUTHORIZATION, TestTokens.bearer("ADMIN"));
        for (int i = 0; i < params.length; i += 2) {
            request.param(params[i], params[i + 1]);
        }
        return mockMvc.perform(request);
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request(String method,
            String path) {
        return switch (method) {
            case "GET" -> get(path);
            case "POST" -> post(path);
            case "PUT" -> put(path);
            case "DELETE" -> delete(path);
            default -> throw new IllegalArgumentException(method);
        };
    }

    private static String body(String name, double price) {
        return body(name, price, null);
    }

    private static String body(String name, double price, String extraField) {
        return "{\"categoryId\":1,\"name\":\"" + name + "\",\"description\":\"A test product.\",\"price\":"
                + java.math.BigDecimal.valueOf(price).setScale(2) + ",\"stockQuantity\":5"
                + (extraField == null ? "" : "," + extraField) + "}";
    }
}

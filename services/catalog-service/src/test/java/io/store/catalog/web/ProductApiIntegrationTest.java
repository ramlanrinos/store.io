package io.store.catalog.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

import org.hibernate.SessionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import com.jayway.jsonpath.JsonPath;

import io.store.catalog.TestJwtKeys;

import jakarta.persistence.EntityManagerFactory;

/** The whole read API against a real MySQL 8.4 with the seeded catalog: HTTP, validation, JPA and Flyway. */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class ProductApiIntegrationTest {

    private static final String PRODUCTS = "/api/v1/products";

    @Container
    @ServiceConnection
    static MySQLContainer mysql = new MySQLContainer("mysql:8.4");

    @DynamicPropertySource
    static void statistics(DynamicPropertyRegistry registry) {
        registry.add("spring.jpa.properties.hibernate.generate_statistics", () -> "true");
        TestJwtKeys.register(registry);
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @AfterEach
    void restoreSeed() {
        jdbc.update("UPDATE products SET active = TRUE");
    }

    // ---- batch lookup by ids (used by the Cart service) ----

    @Test
    void idsReturnsOnlyThoseProductsAsAPage() throws Exception {
        mockMvc.perform(get(PRODUCTS).param("ids", "1,2,3").param("size", "50"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(3))
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.content[*].id", org.hamcrest.Matchers.containsInAnyOrder(1, 2, 3)));
    }

    @Test
    void idsLeavesOutInactiveAndUnknownProducts() throws Exception {
        jdbc.update("UPDATE products SET active = FALSE WHERE id = 2");
        mockMvc.perform(get(PRODUCTS).param("ids", "1,2,999999").param("size", "50"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].id").value(1));
    }

    @Test
    void emptyIdsMatchesNothing() throws Exception {
        mockMvc.perform(get(PRODUCTS).param("ids", ""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(0));
    }

    @Test
    void fiftyIdsAreAllowedAndMoreThanFiftyAreRejected() throws Exception {
        mockMvc.perform(get(PRODUCTS).param("ids", ids(50)).param("size", "50"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(50));
        mockMvc.perform(get(PRODUCTS).param("ids", ids(51)))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
    }

    @Test
    void anIdThatIsNotANumberIsRejected() throws Exception {
        mockMvc.perform(get(PRODUCTS).param("ids", "1,abc"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
    }

    private static String ids(int count) {
        return java.util.stream.IntStream.rangeClosed(1, count).mapToObj(Integer::toString)
                .collect(java.util.stream.Collectors.joining(","));
    }

    // ---- paging ----

    @Test
    void defaultPageHasTwentyProductsAndCorrectTotals() throws Exception {
        mockMvc.perform(get(PRODUCTS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(20))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.totalElements").value(100))
                .andExpect(jsonPath("$.totalPages").value(5));
    }

    @Test
    void sizeAboveTheLimitIsCappedAtFifty() throws Exception {
        mockMvc.perform(get(PRODUCTS).param("size", "1000"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(50))
                .andExpect(jsonPath("$.size").value(50))
                .andExpect(jsonPath("$.totalPages").value(2));
    }

    @Test
    void lastPageIsPartialAndPageBeyondTheEndIsEmpty() throws Exception {
        mockMvc.perform(get(PRODUCTS).param("size", "30").param("page", "3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(10));
        mockMvc.perform(get(PRODUCTS).param("page", "99"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(0))
                .andExpect(jsonPath("$.totalElements").value(100));
    }

    @ParameterizedTest
    @ValueSource(strings = {"page=-1", "size=0", "size=-5", "page=abc", "size=ten", "categoryId=x"})
    void badPagingParametersAreRejected(String query) throws Exception {
        String[] pair = query.split("=");
        mockMvc.perform(get(PRODUCTS).param(pair[0], pair[1]))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
    }

    // ---- search ----

    @Test
    void searchIsCaseInsensitiveAndMatchesInTheMiddleOfAName() throws Exception {
        mockMvc.perform(get(PRODUCTS).param("q", "BLUETOOTH"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.content[*].name",
                        org.hamcrest.Matchers.hasItems("Wireless Bluetooth Earbuds", "Portable Bluetooth Speaker")));
    }

    @Test
    void searchTreatsPercentAndUnderscoreAsPlainCharacters() throws Exception {
        mockMvc.perform(get(PRODUCTS).param("q", "%"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
        mockMvc.perform(get(PRODUCTS).param("q", "_"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    void searchWithNoMatchReturnsAnEmptyPage() throws Exception {
        mockMvc.perform(get(PRODUCTS).param("q", "zzzz-no-such-product"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(0))
                .andExpect(jsonPath("$.totalPages").value(0));
    }

    @Test
    void searchTextLongerThanOneHundredCharactersIsRejected() throws Exception {
        mockMvc.perform(get(PRODUCTS).param("q", "x".repeat(101)))
                .andExpect(status().isBadRequest());
    }

    // ---- filters ----

    @Test
    void filterByCategory() throws Exception {
        mockMvc.perform(get(PRODUCTS).param("categoryId", "4").param("size", "50"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(20))
                .andExpect(jsonPath("$.content[?(@.categoryId != 4)]").isEmpty())
                .andExpect(jsonPath("$.content[0].categoryName").value("Books"));
    }

    @Test
    void filterByPriceRangeIsInclusive() throws Exception {
        MvcResult result = mockMvc.perform(get(PRODUCTS).param("minPrice", "1000").param("maxPrice", "2000")
                        .param("size", "50"))
                .andExpect(status().isOk())
                .andReturn();
        List<Double> prices = JsonPath.read(result.getResponse().getContentAsString(), "$.content[*].price");
        assertThat(prices).isNotEmpty().allMatch(p -> p >= 1000 && p <= 2000);
        assertThat(prices).hasSize(jdbc.queryForObject(
                "SELECT COUNT(*) FROM products WHERE price BETWEEN 1000 AND 2000", Integer.class));
    }

    @Test
    void filtersCombine() throws Exception {
        mockMvc.perform(get(PRODUCTS).param("categoryId", "1").param("maxPrice", "6000").param("q", "usb"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[*].name",
                        org.hamcrest.Matchers.hasItems("USB-C Fast Charger 65W", "LED Desk Lamp with USB Port")))
                .andExpect(jsonPath("$.content[?(@.price > 6000)]").isEmpty());
    }

    @Test
    void minPriceAboveMaxPriceIsRejected() throws Exception {
        mockMvc.perform(get(PRODUCTS).param("minPrice", "500").param("maxPrice", "100"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("minPrice must not be greater than maxPrice."));
    }

    @Test
    void negativePriceFilterIsRejected() throws Exception {
        mockMvc.perform(get(PRODUCTS).param("minPrice", "-1"))
                .andExpect(status().isBadRequest());
    }

    // ---- sorting ----

    @Test
    void sortByPriceAscendingAndDescending() throws Exception {
        List<Double> ascending = prices("price,asc");
        assertThat(ascending).isSortedAccordingTo(Double::compare);
        List<Double> descending = prices("price,desc");
        assertThat(descending).isSortedAccordingTo((a, b) -> Double.compare(b, a));
        assertThat(ascending.get(0)).isEqualTo(650.0);
    }

    @Test
    void sortByNameIsAlphabetical() throws Exception {
        MvcResult result = mockMvc.perform(get(PRODUCTS).param("sort", "name,asc").param("size", "50"))
                .andExpect(status().isOk()).andReturn();
        List<String> names = JsonPath.read(result.getResponse().getContentAsString(), "$.content[*].name");
        assertThat(names).isSortedAccordingTo(String.CASE_INSENSITIVE_ORDER);
    }

    @Test
    void defaultSortIsNewestFirst() throws Exception {
        // The seed creates the products one hour apart in id order, so newest first means the highest id first.
        mockMvc.perform(get(PRODUCTS).param("size", "3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].name").value("Fishing Rod Telescopic 2.4 m"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"id,asc", "password", "price,sideways", "price,asc,extra", "name; DROP TABLE products"})
    void unknownSortFieldsAndDirectionsAreRejected(String sort) throws Exception {
        mockMvc.perform(get(PRODUCTS).param("sort", sort))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM products", Integer.class)).isEqualTo(100);
    }

    @Test
    void pagingThroughASortedListShowsEveryProductExactlyOnce() throws Exception {
        // Many products share a price. The id tie-breaker keeps the order stable, so no product repeats or vanishes.
        List<Integer> ids = new ArrayList<>();
        for (int page = 0; page < 10; page++) {
            MvcResult result = mockMvc.perform(get(PRODUCTS).param("sort", "price,asc")
                            .param("size", "10").param("page", String.valueOf(page)))
                    .andExpect(status().isOk()).andReturn();
            ids.addAll(JsonPath.read(result.getResponse().getContentAsString(), "$.content[*].id"));
        }
        assertThat(ids).hasSize(100);
        assertThat(new HashSet<>(ids)).hasSize(100);
    }

    // ---- inactive products ----

    @Test
    void inactiveProductsAreHiddenFromListsAndDetail() throws Exception {
        Long id = jdbc.queryForObject("SELECT id FROM products WHERE name = 'Wireless Optical Mouse'", Long.class);
        jdbc.update("UPDATE products SET active = FALSE WHERE id = ?", id);

        mockMvc.perform(get(PRODUCTS).param("size", "50").param("q", "optical mouse"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
        mockMvc.perform(get(PRODUCTS))
                .andExpect(jsonPath("$.totalElements").value(99));
        mockMvc.perform(get(PRODUCTS + "/" + id))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
    }

    // ---- detail ----

    @Test
    void detailReturnsEveryPublicField() throws Exception {
        Long id = jdbc.queryForObject("SELECT id FROM products WHERE name = 'Wireless Optical Mouse'", Long.class);
        mockMvc.perform(get(PRODUCTS + "/" + id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.name").value("Wireless Optical Mouse"))
                .andExpect(jsonPath("$.description").value("Quiet clicks and a long-lasting battery."))
                .andExpect(jsonPath("$.categoryName").value("Electronics"))
                .andExpect(jsonPath("$.price").value(1890.0))
                .andExpect(jsonPath("$.stockQuantity").value(120))
                .andExpect(jsonPath("$.imageUrl").doesNotExist())
                .andExpect(jsonPath("$.active").doesNotExist())
                .andExpect(jsonPath("$.createdAt").doesNotExist());
    }

    @Test
    void unknownOrMalformedIdIsHandled() throws Exception {
        mockMvc.perform(get(PRODUCTS + "/999999")).andExpect(status().isNotFound());
        mockMvc.perform(get(PRODUCTS + "/abc")).andExpect(status().isBadRequest());
    }

    // ---- money ----

    @Test
    void priceKeepsTwoDecimalsInTheJsonText() throws Exception {
        Long id = jdbc.queryForObject("SELECT id FROM products WHERE name = 'Wireless Optical Mouse'", Long.class);
        String body = mockMvc.perform(get(PRODUCTS + "/" + id)).andReturn().getResponse().getContentAsString();
        assertThat(body).contains("\"price\":1890.00");
    }

    // ---- categories ----

    @Test
    void categoriesListsAllFive() throws Exception {
        mockMvc.perform(get("/api/v1/categories"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(5))
                .andExpect(jsonPath("$[0].name").value("Electronics"))
                .andExpect(jsonPath("$[0].slug").value("electronics"));
    }

    // ---- efficiency ----

    @Test
    void aPageRunsTheSameNumberOfStatementsWhateverItsSize() throws Exception {
        SessionFactory sessionFactory = entityManagerFactory.unwrap(SessionFactory.class);
        long small = statementsFor(sessionFactory, "5");
        long large = statementsFor(sessionFactory, "50");
        // One query for the rows (category joined in) and one count query. Not one extra query per product.
        assertThat(small).isEqualTo(large).isLessThanOrEqualTo(2);
    }

    private long statementsFor(SessionFactory sessionFactory, String size) throws Exception {
        sessionFactory.getStatistics().clear();
        mockMvc.perform(get(PRODUCTS).param("size", size)).andExpect(status().isOk());
        return sessionFactory.getStatistics().getPrepareStatementCount();
    }

    private List<Double> prices(String sort) throws Exception {
        MvcResult result = mockMvc.perform(get(PRODUCTS).param("sort", sort).param("size", "50"))
                .andExpect(status().isOk()).andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(), "$.content[*].price");
    }
}

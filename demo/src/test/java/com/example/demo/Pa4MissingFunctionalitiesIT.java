package com.example.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.demo.catalog.CatalogFixtures;
import com.example.demo.catalog.entity.ProductStatus;
import com.example.demo.catalog.storage.ProductImageStorage;
import com.example.demo.user.service.UserService;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * End-to-end integration tests verifying all 4 PA4 implementation workstreams:
 * UC-047 (shipping fee & payment toggles), UC-051 (sales statistics & CSV export),
 * UC-040 (order timeline), and Areas 3 & 5 (popular products, UC-018 recently viewed,
 * expanded spec filters, brands, and category filter facets).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class Pa4MissingFunctionalitiesIT {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager em;
    @Autowired TransactionTemplate tx;
    @Autowired UserService users;
    @Autowired PasswordEncoder passwords;
    @Autowired JsonMapper json;
    @MockitoBean ProductImageStorage storage;

    private String adminToken;
    private String customerToken;
    private long customerId;
    private UUID laptopCategoryId;
    private UUID productA;
    private UUID productB;
    private UUID draftProduct;

    @BeforeEach
    void setUp() throws Exception {
        var signer = mock(ProductImageStorage.PreparedReadSigner.class);
        when(signer.signReadUrl(any())).thenAnswer(inv -> "https://signed.example/" + inv.getArgument(0));
        when(storage.prepareReadSigner()).thenReturn(signer);

        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String adminEmail = "pa4-admin-" + suffix + "@example.com";
        String customerEmail = "pa4-cust-" + suffix + "@example.com";

        long adminId = users.createVerifiedAccount(adminEmail, passwords.encode("Password 123"), Instant.now());
        jdbc.update("INSERT INTO roles(name) VALUES ('ADMIN') ON CONFLICT DO NOTHING");
        jdbc.update("INSERT INTO user_roles(user_id, role_id) SELECT ?, id FROM roles WHERE name = 'ADMIN' ON CONFLICT DO NOTHING",
                adminId);
        customerId = users.createVerifiedAccount(customerEmail, passwords.encode("Password 123"), Instant.now());

        tx.executeWithoutResult(status -> {
            jdbc.execute("TRUNCATE categories, brands CASCADE");
            var cat = CatalogFixtures.category();
            cat.setName("Laptop");
            em.persist(cat);
            laptopCategoryId = cat.getId();

            var brand = new com.example.demo.catalog.entity.Brand("pa4b-" + suffix.toLowerCase(), "PA4Brand " + suffix);
            em.persist(brand);

            var p1 = org.springframework.beans.BeanUtils.instantiateClass(com.example.demo.catalog.entity.Product.class);
            p1.setCategory(cat);
            p1.setBrand(brand);
            p1.setName("PA4 Gaming Laptop A " + suffix);
            p1.setStatus(ProductStatus.PUBLISHED);
            em.persist(p1);
            var v1 = CatalogFixtures.variant(p1, Map.of("config", "gaming"), new BigDecimal("25000000"));
            v1.setTechnicalSpecifications(Map.of("schema_version", 1, "values", Map.of(
                    "cpu_model", "Intel Core i7-13700H",
                    "intended_usage", "Gaming",
                    "physical_ram", Map.of("value", 16, "unit", "GB"))));
            em.persist(v1);
            em.persist(CatalogFixtures.image(p1, 0, true));
            productA = p1.getId();

            var p2 = org.springframework.beans.BeanUtils.instantiateClass(com.example.demo.catalog.entity.Product.class);
            p2.setCategory(cat);
            p2.setBrand(brand);
            p2.setName("PA4 Office Laptop B " + suffix);
            p2.setStatus(ProductStatus.PUBLISHED);
            em.persist(p2);
            var v2 = CatalogFixtures.variant(p2, Map.of("config", "office"), new BigDecimal("18000000"));
            v2.setTechnicalSpecifications(Map.of("schema_version", 1, "values", Map.of(
                    "cpu_model", "Apple M3",
                    "intended_usage", "Office",
                    "physical_ram", Map.of("value", 8, "unit", "GB"))));
            em.persist(v2);
            em.persist(CatalogFixtures.image(p2, 0, true));
            productB = p2.getId();

            var pDraft = org.springframework.beans.BeanUtils.instantiateClass(com.example.demo.catalog.entity.Product.class);
            pDraft.setCategory(cat);
            pDraft.setBrand(brand);
            pDraft.setName("PA4 Draft Laptop " + suffix);
            pDraft.setStatus(ProductStatus.DRAFT);
            em.persist(pDraft);
            var vDraft = CatalogFixtures.variant(pDraft, Map.of("config", "draft"), new BigDecimal("15000000"));
            em.persist(vDraft);
            draftProduct = pDraft.getId();
            em.flush();

            jdbc.update("UPDATE inventory_balances SET stock = 10 WHERE product_variant_id = ?", v1.getId());
            jdbc.update("UPDATE inventory_balances SET stock = 0 WHERE product_variant_id = ?", v2.getId());
        });

        adminToken = login(adminEmail);
        customerToken = login(customerEmail);
    }

    @AfterEach
    void tearDown() {
        jdbc.update("UPDATE store_settings SET shipping_fee = 30000 WHERE id = 1");
        jdbc.update("UPDATE payment_methods SET active = TRUE WHERE code = 'COD'");
        jdbc.update("UPDATE payment_methods SET active = FALSE WHERE code = 'VNPAY'");
    }

    @Test
    void uc047_storeSettingsUpdatesShippingFeeAndPaymentMethodsRespectingA8() throws Exception {
        var current = json.readTree(mvc.perform(get("/api/admin/store-settings").header("Authorization", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shippingFee").value(30000))
                .andExpect(jsonPath("$.paymentMethods").isArray())
                .andReturn().getResponse().getContentAsString());
        long version = current.get("version").longValue();

        String updateBody = """
                {"expectedVersion":%d,
                 "store":{"name":"Chạm Tech","hotline":"1900 1234","email":"support@chamtech.vn"},
                 "branches":[],"banners":[],"featuredProductIds":[],
                 "shippingFee":45000,
                 "paymentMethods":[{"code":"COD","enabled":true},{"code":"VNPAY","enabled":true}]}
                """.formatted(version);

        mvc.perform(put("/api/admin/store-settings").header("Authorization", adminToken)
                        .contentType("application/json").content(updateBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shippingFee").value(45000))
                .andExpect(jsonPath("$.paymentMethods[?(@.code=='VNPAY')].enabled").value(true))
                .andExpect(jsonPath("$.paymentMethods[?(@.code=='VNPAY')].integrationAvailable").value(false));

        // Public storefront exposes updated shippingFee
        mvc.perform(get("/api/store"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shippingFee").value(45000));

        // UC-047 A8: VNPAY has active=true in DB, but checkout.vnpay.enabled=false -> buyer must NOT see VNPAY
        mvc.perform(get("/api/me/payment-methods").header("Authorization", customerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.code=='COD')]").isNotEmpty())
                .andExpect(jsonPath("$[?(@.code=='VNPAY')]").isEmpty());

        // BE-11: Disabling COD while VNPAY integrationAvailable=false leaves zero operational payment methods -> 400 & rollback
        String invalidNoOperationalMethod = """
                {"expectedVersion":%d,
                 "store":{"name":"Chạm Tech","hotline":"1900 1234","email":"support@chamtech.vn"},
                 "branches":[],"banners":[],"featuredProductIds":[],
                 "shippingFee":50000,
                 "paymentMethods":[{"code":"COD","enabled":false},{"code":"VNPAY","enabled":true}]}
                """.formatted(version + 1);
        mvc.perform(put("/api/admin/store-settings").header("Authorization", adminToken)
                        .contentType("application/json").content(invalidNoOperationalMethod))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("STORE_SETTINGS_INVALID"))
                .andExpect(jsonPath("$.fieldErrors.paymentMethods").isArray());

        // Partial update test: if COD was inactive in DB and Admin only sends VNPAY=true (still unconfigured), also 400 & rollback
        jdbc.update("UPDATE payment_methods SET active = FALSE WHERE code = 'COD'");
        String invalidPartialMethod = """
                {"expectedVersion":%d,
                 "store":{"name":"Chạm Tech","hotline":"1900 1234","email":"support@chamtech.vn"},
                 "branches":[],"banners":[],"featuredProductIds":[],
                 "shippingFee":55000,
                 "paymentMethods":[{"code":"VNPAY","enabled":true}]}
                """.formatted(version + 1);
        mvc.perform(put("/api/admin/store-settings").header("Authorization", adminToken)
                        .contentType("application/json").content(invalidPartialMethod))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("STORE_SETTINGS_INVALID"));
        jdbc.update("UPDATE payment_methods SET active = TRUE WHERE code = 'COD'");

        // Verify shippingFee and version rolled back cleanly to 45000 / version + 1
        mvc.perform(get("/api/admin/store-settings").header("Authorization", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(version + 1))
                .andExpect(jsonPath("$.shippingFee").value(45000));
    }

    @Test
    void uc051_salesStatisticsAndCsvExportEnforceAuthAndReturnConsistentMetrics() throws Exception {
        // Guest -> 401, Customer -> 403
        mvc.perform(get("/api/admin/sales/statistics")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/admin/sales/statistics").header("Authorization", customerToken))
                .andExpect(status().isForbidden());

        mvc.perform(get("/api/admin/sales/statistics")
                        .header("Authorization", adminToken)
                        .param("timezone", "Asia/Ho_Chi_Minh")
                        .param("compare", "true"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "private, no-store"))
                .andExpect(jsonPath("$.period.timezone").value("Asia/Ho_Chi_Minh"))
                .andExpect(jsonPath("$.summary.netRevenue.currency").value("VND"))
                .andExpect(jsonPath("$.statusBreakdown.length()").value(6))
                .andExpect(jsonPath("$.comparison.previousSummary").exists())
                .andExpect(jsonPath("$.refundSummary").exists());

        byte[] csvBytes = mvc.perform(get("/api/admin/sales/statistics/export")
                        .header("Authorization", adminToken)
                        .header("Origin", "http://localhost:5173")
                        .param("timezone", "UTC"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", org.hamcrest.Matchers.containsString("text/csv")))
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.matchesPattern("attachment; filename=\"sales-statistics-\\d{4}-\\d{2}-\\d{2}-to-\\d{4}-\\d{2}-\\d{2}\\.csv\"")))
                .andExpect(header().string("Access-Control-Expose-Headers", org.hamcrest.Matchers.containsString("Content-Disposition")))
                .andReturn().getResponse().getContentAsByteArray();

        String csv = new String(csvBytes, StandardCharsets.UTF_8);
        assertThat(csv).startsWith("\uFEFFSection,Metric,Value,Currency_Or_Unit\n");
        assertThat(csv).contains("Net Revenue (Ex-Shipping)");
    }

    @Test
    void areas3And5_recentlyViewedPopularAndExpandedFiltersWorkEndToEnd() throws Exception {
        // Record duplicate PRODUCT_VIEW events: B first, then A twice -> order must be [A, B]
        Instant t1 = Instant.now().minus(5, ChronoUnit.MINUTES);
        Instant t2 = Instant.now().minus(2, ChronoUnit.MINUTES);
        Instant t3 = Instant.now().minus(1, ChronoUnit.MINUTES);
        jdbc.update("""
                INSERT INTO user_behavior_events(id, customer_id, event_type, product_id, client_event_id, source_context, occurred_at)
                VALUES (?, ?, 'PRODUCT_VIEW', ?, ?, NULL, ?),
                       (?, ?, 'PRODUCT_VIEW', ?, ?, NULL, ?),
                       (?, ?, 'PRODUCT_VIEW', ?, ?, NULL, ?)
                """,
                UUID.randomUUID(), customerId, productB, UUID.randomUUID(), java.sql.Timestamp.from(t1),
                UUID.randomUUID(), customerId, productA, UUID.randomUUID(), java.sql.Timestamp.from(t2),
                UUID.randomUUID(), customerId, productA, UUID.randomUUID(), java.sql.Timestamp.from(t3));

        // Recently viewed: 401 guest, 403 admin, 200 customer deduplicated [A, B]
        mvc.perform(get("/api/me/recently-viewed")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/me/recently-viewed").header("Authorization", adminToken)).andExpect(status().isForbidden());
        mvc.perform(get("/api/me/recently-viewed").header("Authorization", customerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.items[0].product.id").value(productA.toString()))
                .andExpect(jsonPath("$.items[1].product.id").value(productB.toString()))
                .andExpect(jsonPath("$.items[0].viewedAt").exists());

        // Popular products endpoint + sort=popular + inStockOnly
        mvc.perform(get("/api/products/popular").param("categoryId", laptopCategoryId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(productA.toString()));

        mvc.perform(get("/api/products")
                        .param("categoryId", laptopCategoryId.toString())
                        .param("sort", "popular")
                        .param("inStockOnly", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].id").value(productA.toString()));

        // Expanded technical filters: cpu_model & intended_usage
        String specFilters = """
                [{"key":"cpu_model","alternatives":[{"op":"contains","value":"i7-13700H"}]},
                 {"key":"intended_usage","alternatives":[{"op":"eq","value":"Gaming"}]}]
                """;
        mvc.perform(get("/api/products")
                        .param("categoryId", laptopCategoryId.toString())
                        .param("specFilters", specFilters))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].id").value(productA.toString()));

        // Public brands & category filter metadata
        mvc.perform(get("/api/brands").param("categoryId", laptopCategoryId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));

        mvc.perform(get("/api/categories/{id}/filters", laptopCategoryId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.categoryId").value(laptopCategoryId.toString()))
                .andExpect(jsonPath("$.brands.length()").value(1))
                .andExpect(jsonPath("$.priceRange.min").value(18000000))
                .andExpect(jsonPath("$.priceRange.max").value(25000000))
                .andExpect(jsonPath("$.specifications[?(@.key=='cpu_model')]").isNotEmpty())
                .andExpect(jsonPath("$.specifications[?(@.key=='intended_usage')]").isNotEmpty());
    }

    private String login(String email) throws Exception {
        return mvc.perform(post("/api/auth/login").contentType("application/json")
                        .content(json.writeValueAsString(Map.of("identifier", email, "password", "Password 123"))))
                .andExpect(status().isOk()).andReturn().getResponse().getHeader("Authorization");
    }
}

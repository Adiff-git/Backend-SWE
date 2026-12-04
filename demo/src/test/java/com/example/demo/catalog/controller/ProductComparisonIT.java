package com.example.demo.catalog.controller;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.demo.catalog.CatalogFixtures;
import com.example.demo.catalog.entity.Category;
import com.example.demo.catalog.entity.Product;
import com.example.demo.catalog.entity.ProductStatus;
import com.example.demo.user.service.UserService;
import java.time.Instant;
import org.springframework.security.crypto.password.PasswordEncoder;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@org.springframework.test.context.TestPropertySource(properties = "spring.datasource.url=jdbc:tc:postgresql:17-alpine:///product_comparison")
@Import(ProductSearchControllerIT.Storage.class)
class ProductComparisonIT {
    @Autowired MockMvc mvc;
    @Autowired EntityManager em;
    @Autowired TransactionTemplate tx;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserService users;
    @Autowired PasswordEncoder passwords;
    private final JsonMapper json = JsonMapper.builder().build();

    record ProductIds(UUID product, UUID variant) {}

    @AfterEach
    void clean() {
        jdbc.execute("TRUNCATE users,categories CASCADE");
    }

    @Test
    void comparesFourOrderedProductsAndSelectedVariant() throws Exception {
        UUID category = category("Laptop");
        ProductIds first = product(category, ProductStatus.PUBLISHED, Map.of("physical_ram", "8 GiB"));
        ProductIds second = product(category, ProductStatus.PUBLISHED, Map.of());
        ProductIds third = product(category, ProductStatus.PUBLISHED, Map.of("physical_ram", "8000 MB"));
        ProductIds fourth = product(category, ProductStatus.PUBLISHED, Map.of());
        UUID alternate = tx.execute(status -> {
            var variant = CatalogFixtures.variant(em.find(Product.class, first.product()),
                    Map.of("choice", "large"), BigDecimal.valueOf(400));
            variant.setTechnicalSpecifications(Map.of("schema_version", 1, "values", Map.of("physical_ram", "16 GB")));
            em.persist(variant);
            em.flush();
            return variant.getId();
        });

        compare(List.of(Map.of("productId", third.product()), Map.of("productId", first.product(), "variantId", alternate),
                Map.of("productId", second.product()), Map.of("productId", fourth.product())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.products[0].variantId").value(third.variant().toString()))
                .andExpect(jsonPath("$.products[1].variantId").value(alternate.toString()))
                .andExpect(jsonPath("$.products[1].sellingPrice.amount").value(400))
                .andExpect(jsonPath("$.products[1].availableQuantity").doesNotExist())
                .andExpect(jsonPath("$.products[3].productId").value(fourth.product().toString()))
                .andExpect(jsonPath("$.attributes[0].key").value("physical_ram"))
                .andExpect(jsonPath("$.attributes[0].values[0].amount").value(8))
                .andExpect(jsonPath("$.attributes[0].values[1].amount").value(16))
                .andExpect(jsonPath("$.attributes[0].values[2]").isEmpty());

        compare(List.of(Map.of("productId", first.product()), Map.of("productId", second.product())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.products[0].variantId").value(first.variant().toString()))
                .andExpect(jsonPath("$.attributes[0].values[0].raw").value("8 GiB"))
                .andExpect(jsonPath("$.attributes[0].values[0].amount").isEmpty());
    }

    @Test
    void rejectsInvalidSelectionsWithoutPartialResults() throws Exception {
        UUID laptop = category("Laptop");
        ProductIds first = product(laptop, ProductStatus.PUBLISHED, Map.of());
        ProductIds second = product(laptop, ProductStatus.PUBLISHED, Map.of());
        ProductIds draft = product(laptop, ProductStatus.DRAFT, Map.of());
        ProductIds different = product(category("Tablet"), ProductStatus.PUBLISHED, Map.of());
        Map<String, UUID> item = Map.of("productId", first.product());

        compare(List.of(item)).andExpect(status().isBadRequest());
        compare(List.of(item, item)).andExpect(status().isBadRequest());
        compare(List.of(item, item, item, item, item)).andExpect(status().isBadRequest());
        compare(List.of(item, Map.of("productId", "broken"))).andExpect(status().isBadRequest());
        compare(List.of(item, Map.of("productId", different.product()))).andExpect(status().isBadRequest());
        compare(List.of(item, Map.of("productId", draft.product()))).andExpect(status().isNotFound());
        compare(List.of(item, Map.of("productId", UUID.randomUUID()))).andExpect(status().isNotFound());
        compare(List.of(item, Map.of("productId", second.product(), "variantId", first.variant())))
                .andExpect(status().isNotFound());
        compare(List.of(item, Map.of("productId", second.product(), "variantId", UUID.randomUUID())))
                .andExpect(status().isNotFound());
    }

    @Test
    void authenticatedCustomerCanCompareOutOfStockProductAndCannotChooseDisabledVariant() throws Exception {
        UUID category = category("Laptop");
        ProductIds first = product(category, ProductStatus.PUBLISHED, Map.of());
        ProductIds second = product(category, ProductStatus.PUBLISHED, Map.of());
        UUID disabled = tx.execute(status -> {
            var variant = CatalogFixtures.variant(em.find(Product.class, first.product()),
                    Map.of("choice", "disabled"), BigDecimal.valueOf(200));
            variant.setEnabled(false);
            em.persist(variant);
            em.flush();
            return variant.getId();
        });
        com.example.demo.fixture.inventory.InventoryFixtures.supplyStock(jdbc, first.variant(), 0);
        String email = UUID.randomUUID() + "@example.test";
        users.createVerifiedAccount(email, passwords.encode("Password 123"), Instant.now());
        String authorization = mvc.perform(post("/api/auth/login").contentType("application/json")
                .content(json.writeValueAsString(Map.of("identifier", email, "password", "Password 123"))))
                .andExpect(status().isOk()).andReturn().getResponse().getHeader("Authorization");
        mvc.perform(post("/api/products/compare").header("Authorization", authorization).contentType("application/json")
                .content(json.writeValueAsString(Map.of("items", List.of(
                        Map.of("productId", first.product()), Map.of("productId", second.product()))))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.products[0].stockStatus").value("OUT_OF_STOCK"));
        compare(List.of(Map.of("productId", first.product(), "variantId", disabled),
                Map.of("productId", second.product()))).andExpect(status().isNotFound());
    }

    private UUID category(String name) {
        return tx.execute(status -> {
            Category category = CatalogFixtures.category();
            category.setName(name);
            em.persist(category);
            return category.getId();
        });
    }

    private ProductIds product(UUID category, ProductStatus state, Map<String, Object> facts) {
        return tx.execute(status -> {
            var fixture = CatalogFixtures.persistProduct(em, state);
            fixture.product().setCategory(em.find(Category.class, category));
            fixture.variant().setSellingPrice(BigDecimal.valueOf(100));
            fixture.variant().setTechnicalSpecifications(Map.of("schema_version", 1, "values", facts));
            if (state == ProductStatus.PUBLISHED) em.persist(CatalogFixtures.image(fixture.product(), 0, true));
            em.flush();
            return new ProductIds(fixture.product().getId(), fixture.variant().getId());
        });
    }

    private ResultActions compare(List<?> items) throws Exception {
        return mvc.perform(post("/api/products/compare").contentType("application/json")
                .content(json.writeValueAsString(Map.of("items", items))));
    }
}

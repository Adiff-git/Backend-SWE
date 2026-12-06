package com.example.demo.voucher.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.demo.config.CheckoutIntegrationSupport;
import com.example.demo.checkout.dto.request.CheckoutRequest;
import com.example.demo.checkout.service.CheckoutService;
import com.example.demo.voucher.service.AdminVoucherService;
import com.example.demo.user.service.UserService;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@AutoConfigureMockMvc
@org.springframework.test.context.TestPropertySource(properties = "spring.datasource.hikari.maximum-pool-size=4")
class AdminVoucherIT extends CheckoutIntegrationSupport {
    private static final String BASE = "/api/admin/vouchers";
    @Autowired MockMvc mvc;
    @Autowired JsonMapper json;
    @Autowired UserService users;
    @Autowired CheckoutService checkout;
    @Autowired AdminVoucherService vouchers;
    @Autowired PasswordEncoder passwords;
    private String admin;
    private String customer;
    private long adminId;

    @BeforeEach
    void actors() throws Exception {
        String password = passwords.encode("Password 123");
        String identifier = jdbc.queryForObject("SELECT username FROM users WHERE id=?", String.class, fixture.owner());
        jdbc.update("UPDATE users SET password=?,email=?,email_verified_at=CURRENT_TIMESTAMP WHERE id=?",
                password, UUID.randomUUID() + "@example.com", fixture.owner());
        jdbc.update("INSERT INTO user_roles(user_id,role_id) SELECT ?,id FROM roles WHERE name='USER'", fixture.owner());
        customer = login(identifier);
        String email = UUID.randomUUID() + "@example.com";
        adminId = users.createVerifiedAccount(email, password, Instant.now());
        jdbc.update("INSERT INTO roles(name) VALUES ('ADMIN') ON CONFLICT DO NOTHING");
        jdbc.update("INSERT INTO user_roles(user_id,role_id) SELECT ?,id FROM roles WHERE name='ADMIN'", adminId);
        admin = login(email);
    }

    @ParameterizedTest
    @CsvSource({"PERCENTAGE,50,250,250", "FIXED_AMOUNT,2000,null,1000"})
    void adminGrantReachesWalletAndCheckoutKeepsHistory(String type, int value, String cap, int discount) throws Exception {
        long id = create("ORDER", type, value, cap);
        jdbc.update("UPDATE cart_items SET quantity=1 WHERE id=?", fixture.item());
        mvc.perform(admin(get(BASE).param("q", "ord").param("type", type).param("status", "ACTIVE")
                .param("sort", "CODE_ASC").param("size", "1")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.items[0].id").value(id));
        mvc.perform(admin(patch(BASE + "/" + id).contentType("application/json").content("{\"description\":\"Before issue\"}")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.definition.description").value("Before issue"));

        long grant = body(issue(id, fixture.owner()).andExpect(status().isCreated())).path("walletEntitlementId").asLong();
        mvc.perform(get("/api/me/vouchers/" + grant).header("Authorization", customer)).andExpect(status().isOk());
        mvc.perform(admin(get(BASE + "/" + id))).andExpect(status().isOk())
                .andExpect(jsonPath("$.redeemedCount").value(0)).andExpect(jsonPath("$.grantCount").value(1))
                .andExpect(jsonPath("$.remainingGlobalUsage").value(2));
        mvc.perform(admin(patch(BASE + "/" + id).contentType("application/json").content("{\"discountValue\":2}")))
                .andExpect(status().isConflict());

        mvc.perform(put("/api/me/cart/voucher").header("Authorization", customer).contentType("application/json")
                .content(json.writeValueAsString(Map.of("walletEntitlementId", grant)))).andExpect(status().isOk());
        JsonNode order = purchase().path("order");
        assertThat(order.path("voucherDiscount").path("amount").asInt()).isEqualTo(discount);
        assertThat(order.path("payableTotal").path("amount").asInt()).isEqualTo(31_000 - discount);

        mvc.perform(admin(patch(BASE + "/" + id).contentType("application/json")
                .content("{\"title\":\"Updated\",\"description\":null}"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.remainingGlobalUsage").value(1)).andExpect(jsonPath("$.redeemedCount").value(1));
        changeStatus(id, false).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DISABLED"));
        changeStatus(id, true).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACTIVE"));
        mvc.perform(admin(delete(BASE + "/" + id))).andExpect(status().is4xxClientError());
        assertThat(purchase().path("order")).isEqualTo(order);
    }

    @Test
    void validatesDefinitionsAuthorizationAndIssueEligibility() throws Exception {
        mvc.perform(get(BASE)).andExpect(status().isUnauthorized());
        mvc.perform(get(BASE).header("Authorization", customer)).andExpect(status().isForbidden());
        mvc.perform(get(BASE).header("Authorization", "Bearer invalid")).andExpect(status().isUnauthorized());
        mvc.perform(admin(get(BASE).param("size", "101"))).andExpect(status().isBadRequest());
        postDefinition(definition("BAD", "PERCENTAGE", 101, "null")).andExpect(status().isBadRequest());
        postDefinition(definition("BAD", "PERCENTAGE", 100, "null").replace(
                "\"discountValue\":100", "\"discountValue\":99.999999999999999")).andExpect(status().isBadRequest());
        postDefinition("{\"code\":\"A\",\"code\":\"B\"}").andExpect(status().isBadRequest());
        postDefinition(definition("BAD", "FIXED_AMOUNT", 10, "3")).andExpect(status().isBadRequest());
        String valid = definition("VALID", "FIXED_AMOUNT", 10, "null");
        postDefinition(valid.replace("\"globalUsageLimit\":2", "\"globalUsageLimit\":0")).andExpect(status().isBadRequest());
        postDefinition(valid.replace("\"enabled\":true", """
                "enabled":true,"validFrom":"2028-01-02T00:00:00Z","validUntil":"2028-01-01T00:00:00Z"
                """)).andExpect(status().isBadRequest());
        long id = body(postDefinition(valid).andExpect(status().isCreated())).path("id").asLong();
        postDefinition(valid).andExpect(status().isConflict());
        issue(id, Long.MAX_VALUE).andExpect(status().isNotFound());
        issue(id, adminId).andExpect(status().isNotFound());
        jdbc.update("UPDATE users SET account_status='INACTIVE' WHERE id=?", fixture.owner());
        issue(id, fixture.owner()).andExpect(status().isConflict());
        jdbc.update("UPDATE users SET account_status='ACTIVE' WHERE id=?", fixture.owner());
        changeStatus(id, false).andExpect(status().isOk());
        issue(id, fixture.owner()).andExpect(status().isConflict());
        jdbc.update("UPDATE users SET account_status='INACTIVE' WHERE id=?", adminId);
        mvc.perform(admin(get(BASE))).andExpect(status().isUnauthorized());
    }

    @Test
    void concurrentDuplicateIssueCreatesExactlyOneWalletEntry() throws Exception {
        long id = create("RACE", "PERCENTAGE", 10, "null");
        CountDownLatch start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> { start.await(); return issue(id, fixture.owner()).andReturn().getResponse().getStatus(); });
            var second = pool.submit(() -> { start.await(); return issue(id, fixture.owner()).andReturn().getResponse().getStatus(); });
            start.countDown();
            assertThat(first.get(10, TimeUnit.SECONDS)).isIn(201, 409);
            assertThat(java.util.List.of(first.get(), second.get(10, TimeUnit.SECONDS))).containsExactlyInAnyOrder(201, 409);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM voucher_entitlements WHERE voucher_id=?", Long.class, id)).isOne();
        assertThat(jdbc.queryForObject("SELECT redeemed_count FROM vouchers WHERE id=?", Long.class, id)).isZero();
    }

    @Test
    void deactivationWaitsForInFlightRedemptionAndPreservesReceipt() throws Exception {
        long id = create("LOCK", "PERCENTAGE", 10, "null");
        long grant = body(issue(id, fixture.owner()).andExpect(status().isCreated()))
                .path("walletEntitlementId").asLong();
        mvc.perform(put("/api/me/cart/voucher").header("Authorization", customer).contentType("application/json")
                .content(json.writeValueAsString(Map.of("walletEntitlementId", grant)))).andExpect(status().isOk());
        CountDownLatch redeemed = new CountDownLatch(1);
        CountDownLatch commit = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var purchase = pool.submit(() -> transactions.execute(tx -> {
                var receipt = checkout.checkout(fixture.owner(), "Admin_vs_redemption_42", new CheckoutRequest(fixture.address(), 1L, null));
                redeemed.countDown();
                await(commit);
                return receipt;
            }));
            try {
                await(redeemed);
                var disabling = pool.submit(() -> vouchers.changeStatus(id, false));
                assertThat(awaitVoucherLock()).isTrue();
                commit.countDown();
                assertThat(disabling.get(10, TimeUnit.SECONDS).getRedeemedCount()).isOne();
                assertThat(checkout.checkout(fixture.owner(), "Admin_vs_redemption_42", new CheckoutRequest(fixture.address(), 1L, null)))
                        .usingRecursiveComparison().isEqualTo(purchase.get(10, TimeUnit.SECONDS));
            } finally {
                commit.countDown();
            }
        }
    }

    private boolean awaitVoucherLock() throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        do {
            if (Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS(SELECT 1 FROM pg_stat_activity
                        WHERE datname=current_database() AND wait_event_type='Lock'
                        AND query ILIKE '%FROM vouchers%FOR UPDATE%')
                    """, Boolean.class))) return true;
            Thread.sleep(20);
        } while (System.nanoTime() < deadline);
        return false;
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) throw new AssertionError("Concurrent voucher operation did not finish");
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new AssertionError(failure);
        }
    }

    private String login(String identifier) throws Exception {
        return mvc.perform(post("/api/auth/login").contentType("application/json")
                .content(json.writeValueAsString(Map.of("identifier", identifier, "password", "Password 123"))))
                .andExpect(status().isOk()).andReturn().getResponse().getHeader("Authorization");
    }

    private String definition(String code, String type, int value, String cap) {
        return """
                {"code":"%s","title":"Test voucher","discountType":"%s","discountValue":%d,
                 "minimumSubtotal":100,"maximumDiscount":%s,"globalUsageLimit":2,"perCustomerUsageLimit":1,"enabled":true}
                """.formatted(code, type, value, cap);
    }

    private ResultActions postDefinition(String body) throws Exception {
        return mvc.perform(admin(post(BASE).contentType("application/json").content(body)));
    }

    private long create(String code, String type, int value, String cap) throws Exception {
        return body(postDefinition(definition(code, type, value, cap)).andExpect(status().isCreated())).path("id").asLong();
    }

    private ResultActions changeStatus(long id, boolean enabled) throws Exception {
        return mvc.perform(admin(patch(BASE + "/" + id + "/status").contentType("application/json")
                .content(json.writeValueAsString(Map.of("enabled", enabled)))));
    }

    private ResultActions issue(long id, long owner) throws Exception {
        return mvc.perform(admin(post(BASE + "/" + id + "/grants").contentType("application/json")
                .content(json.writeValueAsString(Map.of("customerId", owner)))));
    }

    private JsonNode purchase() throws Exception {
        return body(mvc.perform(post("/api/me/cart/checkout").header("Authorization", customer)
                .header("Idempotency-Key", "Admin_voucher_test_key").contentType("application/json")
                .content(json.writeValueAsString(Map.of("addressId", fixture.address(), "paymentMethodId", 1L)))).andExpect(status().isCreated()));
    }

    private MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder request) {
        return request.header("Authorization", admin);
    }

    private JsonNode body(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString());
    }
}

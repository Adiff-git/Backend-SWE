package com.example.demo.voucher.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.demo.config.CheckoutIntegrationSupport;
import com.example.demo.user.service.UserService;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@AutoConfigureMockMvc
@TestPropertySource(properties = {"spring.datasource.hikari.maximum-pool-size=4", "voucher.code-attempts-per-minute=100"})
class VoucherCodeEntryIT extends CheckoutIntegrationSupport {
    private static final String ADMIN = "/api/admin/vouchers";
    private static final String CLAIMS = "/api/me/vouchers/claims";
    private static final String CART_VOUCHER = "/api/me/cart/voucher";
    @Autowired MockMvc mvc;
    @Autowired JsonMapper json;
    @Autowired UserService users;
    @Autowired PasswordEncoder passwords;
    private String admin;
    private String customer;

    @BeforeEach
    void actors() throws Exception {
        String password = passwords.encode("Password 123");
        String identifier = jdbc.queryForObject("SELECT username FROM users WHERE id=?", String.class, fixture.owner());
        jdbc.update("UPDATE users SET password=?,email=?,email_verified_at=CURRENT_TIMESTAMP WHERE id=?",
                password, UUID.randomUUID() + "@example.com", fixture.owner());
        jdbc.update("INSERT INTO user_roles(user_id,role_id) SELECT ?,id FROM roles WHERE name='USER'", fixture.owner());
        customer = login(identifier);
        String email = UUID.randomUUID() + "@example.com";
        long adminId = users.createVerifiedAccount(email, password, Instant.now());
        jdbc.update("INSERT INTO roles(name) VALUES ('ADMIN') ON CONFLICT DO NOTHING");
        jdbc.update("INSERT INTO user_roles(user_id,role_id) SELECT ?,id FROM roles WHERE name='ADMIN'", adminId);
        admin = login(email);
        jdbc.update("UPDATE cart_items SET quantity=1 WHERE id=?", fixture.item());
    }

    @Test
    void adminControlsClaimableFlagAndCustomerAddsVoucherByCode() throws Exception {
        long id = create("WELCOME10", 100, false);
        mvc.perform(get(ADMIN + "/" + id).header("Authorization", admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$.definition.claimableByCode").value(false));
        claim("welcome10").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("VOUCHER_CODE_INVALID"));

        mvc.perform(patch(ADMIN + "/" + id).header("Authorization", admin).contentType("application/json")
                .content("{\"claimableByCode\":true}")).andExpect(status().isOk())
                .andExpect(jsonPath("$.definition.claimableByCode").value(true));
        JsonNode added = body(claim("  welcome10 ").andExpect(status().isCreated()));
        long grant = added.path("walletEntitlementId").asLong();
        assertThat(added.path("code").asString()).isEqualTo("WELCOME10");
        assertThat(added.path("applicable").asBoolean()).isTrue();
        claim("WELCOME10").andExpect(status().isOk()).andExpect(jsonPath("$.walletEntitlementId").value(grant));
        mvc.perform(get("/api/me/vouchers").header("Authorization", customer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1));

        // After issuance the discount terms freeze, but the administrator can still stop code claims.
        mvc.perform(patch(ADMIN + "/" + id).header("Authorization", admin).contentType("application/json")
                .content("{\"discountValue\":5}")).andExpect(status().isConflict());
        mvc.perform(patch(ADMIN + "/" + id).header("Authorization", admin).contentType("application/json")
                .content("{\"claimableByCode\":false}")).andExpect(status().isOk())
                .andExpect(jsonPath("$.definition.claimableByCode").value(false));
        // A voucher the customer already holds stays usable by its code.
        claim("welcome10").andExpect(status().isOk()).andExpect(jsonPath("$.walletEntitlementId").value(grant));
    }

    @Test
    void invalidCodesShareOneResponse() throws Exception {
        long disabled = create("OFF", 100, true);
        mvc.perform(patch(ADMIN + "/" + disabled + "/status").header("Authorization", admin).contentType("application/json")
                .content("{\"enabled\":false}")).andExpect(status().isOk());
        create("FUTURE", 100, true, "\"validFrom\":\"2099-01-01T00:00:00Z\",");
        long expired = create("PAST", 100, true);
        jdbc.update("UPDATE vouchers SET valid_until=now()-interval '1 second', valid_from=now()-interval '1 day' WHERE id=?", expired);
        for (String code : new String[] {"MISSING", "OFF", "future", "PAST", "BAD CODE"}) {
            JsonNode error = body(claim(code).andExpect(status().isUnprocessableContent()));
            assertThat(error.path("code").asString()).isEqualTo("VOUCHER_CODE_INVALID");
            assertThat(error.path("detail").asString()).isEqualTo("The voucher code is not valid.");
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM voucher_entitlements", Long.class)).isZero();
    }

    @Test
    void validatesClaimRequestShapeAndAuthorization() throws Exception {
        mvc.perform(post(CLAIMS).contentType("application/json").content("{\"code\":\"A\"}")).andExpect(status().isUnauthorized());
        for (String bad : new String[] {"{}", "{\"code\":\"\"}", "{\"code\":\"  \"}", "{\"code\":1}",
                "{\"code\":\"A\",\"code\":\"B\"}", "{\"code\":\"A\",\"x\":1}", "[]", "{\"code\":\"A\"} {}"}) {
            mvc.perform(post(CLAIMS).header("Authorization", customer).contentType("application/json").content(bad))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(post(CLAIMS).header("Authorization", customer).contentType("text/plain").content("{\"code\":\"A\"}"))
                .andExpect(status().isUnsupportedMediaType());
        mvc.perform(put(CART_VOUCHER).header("Authorization", customer).contentType("application/json")
                .content("{\"code\":\"A\",\"walletEntitlementId\":1}")).andExpect(status().isBadRequest());
        mvc.perform(put(CART_VOUCHER).header("Authorization", customer).contentType("application/json")
                .content("{\"code\":\" \"}")).andExpect(status().isBadRequest());
    }

    @Test
    void cartAppliesCodeAndCheckoutRedeemsIt() throws Exception {
        create("SAVE10", 100, true);
        JsonNode cart = body(applyCode(" save10").andExpect(status().isOk()));
        assertThat(cart.path("voucher").path("code").asString()).isEqualTo("SAVE10");
        long grant = jdbc.queryForObject("SELECT id FROM voucher_entitlements", Long.class);
        // Re-entering the same code reuses the wallet entry instead of granting another.
        applyCode("SAVE10").andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM voucher_entitlements", Long.class)).isOne();

        JsonNode order = body(mvc.perform(post("/api/me/cart/checkout").header("Authorization", customer)
                .header("Idempotency-Key", "Voucher_code_entry_key").contentType("application/json")
                .content(json.writeValueAsString(Map.of("addressId", fixture.address(), "paymentMethodId", 1L))))
                .andExpect(status().isCreated())).path("order");
        assertThat(order.path("voucher").path("walletEntitlementId").asLong()).isEqualTo(grant);
        assertThat(order.path("voucherDiscount").path("amount").asInt()).isPositive();
        claim("SAVE10").andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("VOUCHER_ALREADY_USED"));
    }

    @Test
    void rejectedCartSelectionDoesNotKeepTheClaim() throws Exception {
        long first = create("FIRST", 100, true);
        create("BIG", 10_000_000, true);
        applyCode("FIRST").andExpect(status().isOk());
        applyCode("BIG").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.reason").value("MINIMUM_SUBTOTAL_NOT_MET"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM voucher_entitlements", Long.class)).isOne();
        assertThat(jdbc.queryForObject("""
                SELECT e.voucher_id FROM carts c JOIN voucher_entitlements e ON e.id=c.voucher_entitlement_id WHERE c.user_id=?
                """, Long.class, fixture.owner())).isEqualTo(first);
    }

    @Test
    void concurrentClaimsCreateOneWalletEntry() throws Exception {
        long id = create("RACE", 100, true);
        CountDownLatch start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> { start.await(); return claim("RACE").andReturn().getResponse().getStatus(); });
            var second = pool.submit(() -> { start.await(); return claim("RACE").andReturn().getResponse().getStatus(); });
            start.countDown();
            assertThat(java.util.List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(201, 200);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM voucher_entitlements WHERE voucher_id=?", Long.class, id)).isOne();
    }

    @Test
    void repeatedAttemptsAreRateLimited() throws Exception {
        ResultActions last = null;
        for (int attempt = 0; attempt <= 100; attempt++) {
            last = claim("GUESS" + attempt);
            if (last.andReturn().getResponse().getStatus() == 429) break;
        }
        last.andExpect(status().isTooManyRequests()).andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.code").value("VOUCHER_CODE_RATE_LIMITED"));
        applyCode("ANY").andExpect(status().isTooManyRequests());
    }

    private long create(String code, int minimumSubtotal, boolean claimable) throws Exception {
        return create(code, minimumSubtotal, claimable, "");
    }

    private long create(String code, int minimumSubtotal, boolean claimable, String extra) throws Exception {
        String body = """
                {"code":"%s","title":"Code voucher",%s"discountType":"PERCENTAGE","discountValue":10,
                 "minimumSubtotal":%d,"globalUsageLimit":5,"enabled":true,"claimableByCode":%s}
                """.formatted(code, extra, minimumSubtotal, claimable);
        return body(mvc.perform(post(ADMIN).header("Authorization", admin).contentType("application/json").content(body))
                .andExpect(status().isCreated())).path("id").asLong();
    }

    private ResultActions claim(String code) throws Exception {
        return mvc.perform(post(CLAIMS).header("Authorization", customer).contentType("application/json")
                .content(json.writeValueAsString(Map.of("code", code))));
    }

    private ResultActions applyCode(String code) throws Exception {
        return mvc.perform(put(CART_VOUCHER).header("Authorization", customer).contentType("application/json")
                .content(json.writeValueAsString(Map.of("code", code))));
    }

    private String login(String identifier) throws Exception {
        return mvc.perform(post("/api/auth/login").contentType("application/json")
                .content(json.writeValueAsString(Map.of("identifier", identifier, "password", "Password 123"))))
                .andExpect(status().isOk()).andReturn().getResponse().getHeader("Authorization");
    }

    private JsonNode body(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString());
    }
}

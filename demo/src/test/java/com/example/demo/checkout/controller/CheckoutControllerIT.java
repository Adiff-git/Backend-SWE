package com.example.demo.checkout.controller;

import com.example.demo.config.CheckoutIntegrationSupport;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;

@AutoConfigureMockMvc
class CheckoutControllerIT extends CheckoutIntegrationSupport {
    @Autowired MockMvc mvc;
    @Autowired PasswordEncoder passwords;
    @Autowired JsonMapper json;
    String token;
    String identifier;
    String refreshToken;
    final java.util.List<Long> customRoles = new java.util.ArrayList<>();

    @AfterEach void removeCustomRoles() {
        for (Long role : customRoles) {
            jdbc.update("DELETE FROM user_roles WHERE role_id=?",role);
            jdbc.update("DELETE FROM role_permissions WHERE role_id=?",role);
            jdbc.update("DELETE FROM roles WHERE id=?",role);
        }
    }

    @BeforeEach void loginFixtureCustomer() throws Exception {
        identifier = jdbc.queryForObject("SELECT username FROM users WHERE id=?",String.class,fixture.owner());
        jdbc.update("UPDATE users SET password=?,email=?,email_verified_at=CURRENT_TIMESTAMP WHERE id=?",
                passwords.encode("Password 123"),"checkout-"+UUID.randomUUID()+"@example.com",fixture.owner());
        jdbc.update("INSERT INTO user_roles(user_id,role_id) SELECT ?,id FROM roles WHERE name='USER'",fixture.owner());
        token = login();
    }

    String login() throws Exception {
        org.springframework.mock.web.MockHttpServletResponse response=mvc.perform(post("/api/auth/login").contentType("application/json")
                .content(json.writeValueAsString(Map.of("identifier",identifier,"password","Password 123"))))
                .andExpect(status().isOk()).andReturn().getResponse();
        refreshToken=json.readTree(response.getContentAsString()).get("refreshToken").asString();
        return response.getHeader("Authorization");
    }

    MockHttpServletRequestBuilder checkout(String key, Long address) {
        return post("/api/me/cart/checkout").header("Authorization",token).header("Idempotency-Key",key)
                .contentType("application/json").content(json.writeValueAsString(Map.of("addressId", address, "paymentMethodId", 1L)));
    }

    @Test void checkout_shouldExposeActiveCodAndPersistCheckoutFields() throws Exception {
        long disabled = jdbc.queryForObject("""
                INSERT INTO payment_methods(code, name, active) VALUES ('INACTIVE_TEST', 'Inactive', FALSE) RETURNING id
                """, Long.class);
        try {
            mvc.perform(get("/api/me/payment-methods")).andExpect(status().isUnauthorized());
            var methods = json.readTree(mvc.perform(get("/api/me/payment-methods").header("Authorization", token))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
            assertThat(methods.size()).isEqualTo(1);
            assertThat(methods.get(0).get("code").asText()).isEqualTo("COD");
            long cod = methods.get(0).get("id").longValue();
            String key = "Api_checkout_fields_123";
            String note = "Gọi trước khi giao";
            for (long invalid : List.of(disabled, Long.MAX_VALUE)) {
                mvc.perform(checkout(key, fixture.address()).content(json.writeValueAsString(
                        Map.of("addressId", fixture.address(), "paymentMethodId", invalid, "note", note))))
                        .andExpect(status().isBadRequest());
            }
            assertThat(jdbc.queryForObject("SELECT count(*) FROM orders", Long.class)).isZero();
            String command = json.writeValueAsString(Map.of("addressId", fixture.address(), "paymentMethodId", cod, "note", note));
            var receipt = json.readTree(mvc.perform(checkout(key, fixture.address()).content(command))
                    .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
            var order = receipt.get("order");
            long id = order.get("id").longValue();
            assertThat(order.get("shippingFee").get("amount").longValue()).isEqualTo(30_000);
            assertThat(order.get("payableTotal").get("amount").longValue())
                    .isEqualTo(order.get("merchandiseTotal").get("amount").longValue() + 30_000);
            assertThat(order.get("paymentMethodId").longValue()).isEqualTo(cod);
            assertThat(order.get("note").asText()).isEqualTo(note);
            assertThat(jdbc.queryForObject("SELECT customer_note FROM orders WHERE id = ?", String.class, id)).isEqualTo(note);
            assertThat(jdbc.queryForObject("SELECT payment_method_id FROM orders WHERE id = ?", Long.class, id)).isEqualTo(cod);
            var detail = json.readTree(mvc.perform(get("/api/me/orders/" + id).header("Authorization", token))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
            for (String field : List.of("shippingFee", "paymentMethodId", "note", "payableTotal")) {
                assertThat(detail.get(field)).isEqualTo(order.get(field));
            }

            var replay = json.readTree(mvc.perform(checkout(key, fixture.address()).content(command))
                    .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
            assertThat(replay).isEqualTo(receipt);
            for (Map<String, Object> change : List.of(
                    Map.<String, Object>of("addressId", fixture.address(), "paymentMethodId", cod, "note", "Different"),
                    Map.<String, Object>of("addressId", fixture.address(), "paymentMethodId", disabled, "note", note))) {
                mvc.perform(checkout(key, fixture.address()).content(json.writeValueAsString(change)))
                        .andExpect(status().isConflict());
            }
            assertThat(jdbc.queryForObject("SELECT count(*) FROM orders", Long.class)).isEqualTo(1);
        } finally {
            jdbc.update("DELETE FROM payment_methods WHERE id = ?", disabled);
        }
    }

    @Test void checkout_shouldReturnPrivateCreatedReceiptAndExistingHistory() throws Exception {
        org.springframework.mock.web.MockHttpServletResponse response = mvc.perform(checkout("Api_checkout_key_1",fixture.address()))
                .andExpect(status().isCreated()).andExpect(header().string("Cache-Control","private, no-store"))
                .andReturn().getResponse();
        JsonNode receipt = json.readTree(response.getContentAsString());
        Long id = receipt.get("order").get("id").longValue();
        assertThat(response.getHeader("Location")).isEqualTo("/api/me/orders/"+id);
        assertThat(receipt.get("order").get("items").size()).isEqualTo(1);
        assertThat(receipt.get("order").get("recipientNameSnapshot").asText()).isEqualTo("Recipient");
        JsonNode page = json.readTree(mvc.perform(get("/api/me/orders?status=PENDING").header("Authorization",token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(page.get("items").get(0).get("id").longValue()).isEqualTo(id);
        JsonNode detail = json.readTree(mvc.perform(get("/api/me/orders/"+id).header("Authorization",token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(detail.get("id").longValue()).isEqualTo(id);
        assertThat(jdbc.queryForList("SELECT id FROM cart_items",Long.class)).containsExactly(fixture.unselected());
    }

    @Test void checkout_shouldHideForeignAndUnknownAddressesAndKeepKeyReusable() throws Exception {
        Long foreignAddress = jdbc.queryForObject("INSERT INTO addresses(user_id,recipient_name,recipient_phone,address_text,is_default) VALUES (?,'Foreign','0123456789','Hidden',TRUE) RETURNING id",Long.class,fixture.foreign());
        String detail = null;
        for (Long address : List.of(foreignAddress,Long.MAX_VALUE)) {
            JsonNode error = json.readTree(mvc.perform(checkout("Api_reusable_key_1",address))
                    .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString());
            if (detail == null) detail = error.get("detail").asText();
            else assertThat(error.get("detail").asText()).isEqualTo(detail);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM orders",Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM checkout_receipts",Integer.class)).isZero();
        mvc.perform(checkout("Api_reusable_key_1",fixture.address())).andExpect(status().isCreated());
    }

    @org.junit.jupiter.params.ParameterizedTest @org.junit.jupiter.params.provider.ValueSource(booleans={false,true})
    void checkout_shouldRequireCurrentCheckoutGrantWithoutAdditionalDomainGrants(boolean withVoucher) throws Exception {
        if(withVoucher) provisionSelectedVoucher();
        jdbc.update("DELETE FROM user_roles WHERE user_id=?",fixture.owner());
        mvc.perform(checkout("Api_grant_key_123",fixture.address())).andExpect(status().isForbidden());
        Long role = jdbc.queryForObject("INSERT INTO roles(name) VALUES (?) RETURNING id",Long.class,"CHECKOUT_ONLY_"+UUID.randomUUID());
        customRoles.add(role);
        jdbc.update("INSERT INTO user_roles(user_id,role_id) VALUES (?,?)",fixture.owner(),role);
        jdbc.update("INSERT INTO role_permissions(role_id,permission_id) SELECT ?,id FROM permissions WHERE name='MANAGE_CHECKOUT'",role);
        JsonNode body = json.readTree(mvc.perform(checkout("Api_grant_key_123",fixture.address()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        assertThat(body.get("order").get("voucherDiscount").get("amount").intValue()).isEqualTo(withVoucher ? 10 : 0);
        mvc.perform(get("/api/me/orders/"+body.get("order").get("id").longValue()).header("Authorization",token))
                .andExpect(status().isForbidden());
        jdbc.update("DELETE FROM role_permissions WHERE role_id=?",role);
        mvc.perform(checkout("Api_grant_key_123",fixture.address())).andExpect(status().isForbidden());
        jdbc.update("INSERT INTO role_permissions(role_id,permission_id) SELECT ?,id FROM permissions WHERE name='MANAGE_CHECKOUT'",role);
        mvc.perform(checkout("Api_grant_key_123",fixture.address())).andExpect(status().isCreated());
    }

    @Test void checkout_shouldExposeLocationForBrowserAndRejectInactiveIdentity() throws Exception {
        mvc.perform(checkout("Api_browser_key_1",fixture.address()).header("Origin","http://localhost:3000"))
                .andExpect(status().isCreated()).andExpect(header().string("Access-Control-Expose-Headers","Authorization, Location, Content-Disposition"));
        jdbc.update("UPDATE users SET account_status='INACTIVE' WHERE id=?",fixture.owner());
        mvc.perform(checkout("Api_browser_key_1",fixture.address())).andExpect(status().isUnauthorized());
    }

    @Test void checkout_shouldRecoverOriginalReceiptAfterLostResponseAddressDeletionCartChangeAndCancellation() throws Exception {
        JsonNode original=json.readTree(mvc.perform(checkout("Lost_response_12345",fixture.address()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        Long order=original.get("order").get("id").longValue();
        // Discarded HTTP result models a committed response the caller never received.
        jdbc.update("UPDATE cart_items SET selected=TRUE,quantity=3 WHERE id=?",fixture.unselected());
        jdbc.update("DELETE FROM addresses WHERE id=?",fixture.address());
        mvc.perform(post("/api/me/orders/"+order+"/cancel").header("Authorization",token)).andExpect(status().isNoContent());
        JsonNode replay=json.readTree(mvc.perform(checkout("Lost_response_12345",fixture.address()))
                .andExpect(status().isCreated()).andExpect(header().string("Location","/api/me/orders/"+order))
                .andReturn().getResponse().getContentAsString());
        assertThat(replay).isEqualTo(original);
        assertThat(jdbc.queryForObject("SELECT status FROM orders WHERE id=?",String.class,order)).isEqualTo("CANCELLED");
        assertThat(jdbc.queryForObject("SELECT quantity FROM cart_items WHERE id=?",Integer.class,fixture.unselected())).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM orders",Integer.class)).isEqualTo(1);
        mvc.perform(checkout("Lost_response_12345",Long.MAX_VALUE)).andExpect(status().isConflict());
        mvc.perform(checkout("Lost_response_12345",fixture.address())).andExpect(status().isCreated());
    }

    @Test void checkout_shouldRetainReceiptAcrossLogoutAndNewSessionWithoutAllowingRevokedToken() throws Exception {
        JsonNode original=json.readTree(mvc.perform(checkout("Session_replay_1234",fixture.address()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        mvc.perform(post("/api/auth/logout").contentType("application/json")
                .content(json.writeValueAsString(Map.of("refreshToken",refreshToken)))).andExpect(status().isNoContent());
        mvc.perform(checkout("Session_replay_1234",fixture.address())).andExpect(status().isUnauthorized());
        token=login();
        JsonNode replay=json.readTree(mvc.perform(checkout("Session_replay_1234",fixture.address()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        assertThat(replay).isEqualTo(original);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM orders",Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM checkout_receipts",Integer.class)).isEqualTo(1);
    }

    @Test void checkout_shouldReturnVoucherReceiptAndPreserveReplayWithoutLiveEligibility() throws Exception {
        long grant=transactions.execute(tx -> {
            long definition=com.example.demo.fixture.voucher.VoucherFixtures.definition(jdbc,"API_"+System.nanoTime(),"FIXED_AMOUNT",java.math.BigDecimal.TEN,1L,1L);
            long usage=com.example.demo.fixture.voucher.VoucherFixtures.usage(jdbc,definition,fixture.owner());
            return com.example.demo.fixture.voucher.VoucherFixtures.grant(jdbc,definition,fixture.owner(),usage,java.time.Instant.now().minusSeconds(1));
        });
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/me/cart/voucher").header("Authorization",token).contentType("application/json").content("{\"walletEntitlementId\":"+grant+"}")).andExpect(status().isOk());
        String original=mvc.perform(checkout("Api_voucher_key_123",fixture.address())).andExpect(status().isCreated()).andExpect(header().string("Cache-Control","private, no-store")).andReturn().getResponse().getContentAsString();
        JsonNode receipt=json.readTree(original);
        assertThat(receipt.get("order").get("voucherDiscount").get("amount").intValue()).isEqualTo(10);
        assertThat(receipt.get("order").get("voucher").get("walletEntitlementId").longValue()).isEqualTo(grant);
        var id=receipt.get("order").get("id").longValue();
        var detail=json.readTree(mvc.perform(get("/api/me/orders/"+id).header("Authorization",token)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(detail.get("voucher")).isEqualTo(receipt.get("order").get("voucher"));
        assertThat(detail.get("voucherDiscount")).isEqualTo(receipt.get("order").get("voucherDiscount"));
        jdbc.update("UPDATE vouchers SET enabled=FALSE");
        assertThat(json.readTree(mvc.perform(checkout("Api_voucher_key_123",fixture.address())).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString())).isEqualTo(receipt);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM orders",Long.class)).isOne();
    }

    private void provisionSelectedVoucher() {
        transactions.executeWithoutResult(tx -> {
            long definition=com.example.demo.fixture.voucher.VoucherFixtures.definition(jdbc,"PERMISSION","FIXED_AMOUNT",java.math.BigDecimal.TEN,null,null);
            long usage=com.example.demo.fixture.voucher.VoucherFixtures.usage(jdbc,definition,fixture.owner());
            long grant=com.example.demo.fixture.voucher.VoucherFixtures.grant(jdbc,definition,fixture.owner(),usage,java.time.Instant.now().minusSeconds(1));
            jdbc.update("UPDATE carts SET voucher_entitlement_id=?,voucher_selection_revision=voucher_selection_revision+1 WHERE id=?",grant,fixture.cart());
        });
    }
}

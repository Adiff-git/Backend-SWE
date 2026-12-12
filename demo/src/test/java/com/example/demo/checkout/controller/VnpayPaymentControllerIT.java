package com.example.demo.checkout.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.demo.checkout.payment.VnpayClient;
import com.example.demo.config.CheckoutIntegrationSupport;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.json.JsonMapper;

/** T018 / T029 / V15 / V16 / V23 / V24: the VNPAY HTTP contract, callbacks and buyer isolation. */
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "checkout.vnpay.enabled=true", "checkout.vnpay.tmn-code=TESTCODE", "checkout.vnpay.hash-secret=test-secret",
        "checkout.vnpay.return-url=https://shop.example.test/payment/return",
        "checkout.vnpay.ipn-url=https://shop.example.test/api/payments/vnpay/ipn",
        "checkout.payment.callback-rate-limit=20"})
class VnpayPaymentControllerIT extends CheckoutIntegrationSupport {
    private static final long PAYABLE = 32_000;
    @Autowired MockMvc mvc;
    @Autowired PasswordEncoder passwords;
    @Autowired JsonMapper json;
    @Autowired com.example.demo.user.service.UserService users;
    private String token;
    private long vnpay;

    @BeforeEach void login() throws Exception {
        jdbc.update("UPDATE payment_methods SET active=TRUE WHERE code='VNPAY'");
        vnpay = jdbc.queryForObject("SELECT id FROM payment_methods WHERE code='VNPAY'", Long.class);
        String identifier = jdbc.queryForObject("SELECT username FROM users WHERE id=?", String.class, fixture.owner());
        jdbc.update("UPDATE users SET password=?,email=?,email_verified_at=CURRENT_TIMESTAMP WHERE id=?",
                passwords.encode("Password 123"), "vnpay-" + UUID.randomUUID() + "@example.com", fixture.owner());
        jdbc.update("INSERT INTO user_roles(user_id,role_id) SELECT ?,id FROM roles WHERE name='USER'", fixture.owner());
        token = mvc.perform(post("/api/auth/login").contentType("application/json")
                .content(json.writeValueAsString(Map.of("identifier", identifier, "password", "Password 123"))))
                .andExpect(status().isOk()).andReturn().getResponse().getHeader("Authorization");
    }

    @AfterEach void clean() {
        jdbc.update("UPDATE payment_methods SET active=FALSE WHERE code='VNPAY'");
        com.example.demo.fixture.checkout.VnpayPaymentFixtures.clean(jdbc);
    }

    private MockHttpServletRequestBuilder checkout(String key, long method, Object points) {
        Map<String, Object> body = new java.util.HashMap<>(Map.of("addressId", fixture.address(), "paymentMethodId", method));
        if (points != null) body.put("pointsToUse", points);
        return post("/api/me/cart/checkout").header("Authorization", token).header("Idempotency-Key", key)
                .contentType("application/json").content(json.writeValueAsString(body));
    }

    private Map<String, String> signed(String txnRef, String code, String status, long wireAmount, Instant payDate, boolean valid) {
        Map<String, String> p = new TreeMap<>();
        p.put("vnp_TmnCode", "TESTCODE");
        p.put("vnp_TxnRef", txnRef);
        p.put("vnp_Amount", Long.toString(wireAmount));
        p.put("vnp_ResponseCode", code);
        p.put("vnp_TransactionStatus", status);
        p.put("vnp_TransactionNo", "NO" + System.nanoTime());
        if (payDate != null) p.put("vnp_PayDate", VnpayClient.format(payDate));
        try {
            String data = p.entrySet().stream().map(e -> e.getKey() + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.US_ASCII))
                    .collect(Collectors.joining("&"));
            Mac mac = Mac.getInstance("HmacSHA512");
            mac.init(new SecretKeySpec("test-secret".getBytes(StandardCharsets.UTF_8), "HmacSHA512"));
            p.put("vnp_SecureHash", valid ? java.util.HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8))) : "0".repeat(128));
        } catch (java.security.GeneralSecurityException e) { throw new IllegalStateException(e); }
        return p;
    }

    private MockHttpServletRequestBuilder callback(String path, Map<String, String> params) {
        var request = get(path);
        params.forEach(request::param);
        return request;
    }

    @Test
    void acceptedCheckout_shouldReturn202WithTheSessionLocationAndReplayTheSameUrl() throws Exception {
        var first = mvc.perform(checkout("Http_vnpay_key_000001", vnpay, null))
                .andExpect(status().isAccepted())
                .andExpect(header().string("Cache-Control", "private, no-store"))
                .andExpect(jsonPath("$.status").value("AWAITING_PAYMENT"))
                .andExpect(jsonPath("$.totalVnd").value(PAYABLE)).andExpect(jsonPath("$.pointsUsedVnd").value(0))
                .andExpect(jsonPath("$.amountVnd").value(PAYABLE)).andExpect(jsonPath("$.paymentUrl").isString())
                .andExpect(jsonPath("$.orderId").doesNotExist()).andExpect(jsonPath("$.txnRef").doesNotExist())
                .andReturn().getResponse();
        var body = json.readTree(first.getContentAsString());
        long id = body.get("paymentId").longValue();
        assertThat(first.getHeader("Location")).isEqualTo("/api/me/checkout/payments/" + id);

        var replay = mvc.perform(checkout("Http_vnpay_key_000001", vnpay, null)).andExpect(status().isAccepted()).andReturn().getResponse();
        assertThat(json.readTree(replay.getContentAsString()).get("paymentUrl").asText()).isEqualTo(body.get("paymentUrl").asText());
        mvc.perform(checkout("Http_vnpay_key_000001", vnpay, 1_000)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CHECKOUT_KEY_CONFLICT"));
        // The held cart line blocks any other checkout, and the whole attempt is rejected.
        mvc.perform(checkout("Http_other_key_0000001", 1L, null)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CHECKOUT_CART_HELD"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders WHERE customer_id=?", Long.class, fixture.owner())).isZero();
    }

    @Test
    void paymentUrl_shouldCarryTheBuyersAddress() throws Exception {
        var body = json.readTree(mvc.perform(checkout("Http_ip_key_0000000001", vnpay, null).with(r -> { r.setRemoteAddr("203.0.113.9"); return r; }))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString());
        assertThat(body.get("paymentUrl").asText()).contains("vnp_IpAddr=203.0.113.9");
    }

    @Test
    void amountOutsideTheProviderRange_shouldBe422BeforeAnySession() throws Exception {
        jdbc.update("UPDATE users SET points=40000 WHERE id=?", fixture.owner());
        mvc.perform(checkout("Http_range_key_00000002", vnpay, 28_000)).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("VNPAY_AMOUNT_OUT_OF_RANGE"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM checkout_payment_sessions WHERE user_id=?", Long.class, fixture.owner())).isZero();
    }

    @Test
    void statusEndpoint_shouldBeOwnedPrivateAndHideTheUrlAtTheDeadline() throws Exception {
        var created = json.readTree(mvc.perform(checkout("Http_status_key_00001", vnpay, null)).andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString());
        long id = created.get("paymentId").longValue();
        mvc.perform(get("/api/me/checkout/payments/" + id).header("Authorization", token)).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "private, no-store")).andExpect(jsonPath("$.paymentUrl").isString());
        mvc.perform(get("/api/me/checkout/payments/" + id)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/me/checkout/payments/" + (id + 1000)).header("Authorization", token)).andExpect(status().isNotFound());

        jdbc.update("UPDATE checkout_payment_sessions SET quoted_at=?, expires_at=?, hold_until=? WHERE id=?",
                java.sql.Timestamp.from(Instant.now().minusSeconds(7200)), java.sql.Timestamp.from(Instant.now().minusSeconds(1)),
                java.sql.Timestamp.from(Instant.now().plusSeconds(3000)), id);
        mvc.perform(get("/api/me/checkout/payments/" + id).header("Authorization", token)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("AWAITING_PAYMENT")).andExpect(jsonPath("$.paymentUrl").doesNotExist());
    }

    @Test
    void signedIpn_shouldCompleteTheOrderOverHttpAndReplaysReturnTheFinishedSession() throws Exception {
        long id = json.readTree(mvc.perform(checkout("Http_ipn_key_0000001", vnpay, null)).andReturn().getResponse().getContentAsString())
                .get("paymentId").longValue();
        String ref = jdbc.queryForObject("SELECT txn_ref FROM checkout_payment_sessions WHERE id=?", String.class, id);

        mvc.perform(callback("/api/payments/vnpay/ipn", signed(ref, "00", "00", PAYABLE * 100, Instant.now().minusSeconds(20), false)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.RspCode").value("97"));
        mvc.perform(callback("/api/payments/vnpay/ipn", signed(ref, "00", "00", PAYABLE * 100, Instant.now().minusSeconds(20), true)))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.RspCode").value("00")).andExpect(jsonPath("$.Message").value("Confirm Success"));

        mvc.perform(get("/api/me/checkout/payments/" + id).header("Authorization", token)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ORDER_CREATED")).andExpect(jsonPath("$.orderId").isNumber())
                .andExpect(jsonPath("$.paidAt").exists()).andExpect(jsonPath("$.paymentUrl").doesNotExist())
                .andExpect(jsonPath("$.receipt.order.status").value("CONFIRMED"));
        mvc.perform(checkout("Http_ipn_key_0000001", vnpay, null)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ORDER_CREATED"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders WHERE customer_id=?", Long.class, fixture.owner())).isEqualTo(1);
    }

    @Test
    void browserReturn_shouldVerifyAndReportWithoutChangingState() throws Exception {
        long id = json.readTree(mvc.perform(checkout("Http_return_key_000001", vnpay, null)).andReturn().getResponse().getContentAsString())
                .get("paymentId").longValue();
        String ref = jdbc.queryForObject("SELECT txn_ref FROM checkout_payment_sessions WHERE id=?", String.class, id);
        mvc.perform(callback("/api/payments/vnpay/return", signed(ref, "00", "00", PAYABLE * 100, Instant.now(), true)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.verified").value(true)).andExpect(jsonPath("$.status").value("AWAITING_PAYMENT"));
        mvc.perform(callback("/api/payments/vnpay/return", signed(ref, "00", "00", PAYABLE * 100, Instant.now(), false)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.verified").value(false));
        assertThat(jdbc.queryForObject("SELECT state FROM checkout_payment_sessions WHERE id=?", String.class, id)).isEqualTo("AWAITING_PAYMENT");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM checkout_payment_evidence e JOIN checkout_payment_sessions s ON s.id=e.session_id WHERE s.user_id=?", Long.class, fixture.owner())).isZero();
    }

    @Test
    void callbackFlood_shouldBeAnswered429WithoutTouchingState() throws Exception {
        for (int i = 0; i < 20; i++) {
            mvc.perform(callback("/api/payments/vnpay/ipn", signed("Vunknown" + i, "00", "00", 1000000, Instant.now(), true).entrySet().stream()
                    .collect(java.util.stream.Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue)))
                    .with(r -> { r.setRemoteAddr("198.51.100.77"); return r; })).andExpect(status().isOk());
        }
        mvc.perform(callback("/api/payments/vnpay/ipn", Map.of()).with(r -> { r.setRemoteAddr("198.51.100.77"); return r; }))
                .andExpect(status().isTooManyRequests()).andExpect(header().exists("Retry-After"));
        mvc.perform(callback("/api/payments/vnpay/ipn", Map.of()).with(r -> { r.setRemoteAddr("198.51.100.78"); return r; }))
                .andExpect(status().isOk());
    }

    @Test
    void ipnAcknowledgements_shouldSeparateDuplicateUnknownAndWrongAmountObservations() throws Exception {
        long id = json.readTree(mvc.perform(checkout("Http_ack_key_000000001", vnpay, null)).andReturn().getResponse().getContentAsString())
                .get("paymentId").longValue();
        String ref = jdbc.queryForObject("SELECT txn_ref FROM checkout_payment_sessions WHERE id=?", String.class, id);
        Instant paid = Instant.now().minusSeconds(20);
        var capture = signed(ref, "00", "00", PAYABLE * 100, paid, true);

        mvc.perform(callback("/api/payments/vnpay/ipn", signed("Vmissingreference", "00", "00", PAYABLE * 100, paid, true)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.RspCode").value("01"));
        mvc.perform(callback("/api/payments/vnpay/ipn", signed(ref, "00", "00", (PAYABLE - 1) * 100, paid, true)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.RspCode").value("04"));
        assertThat(jdbc.queryForObject("SELECT state FROM checkout_payment_sessions WHERE id=?", String.class, id)).isEqualTo("AWAITING_PAYMENT");
        mvc.perform(callback("/api/payments/vnpay/ipn", capture)).andExpect(jsonPath("$.RspCode").value("00"));
        mvc.perform(callback("/api/payments/vnpay/ipn", capture)).andExpect(status().isOk()).andExpect(jsonPath("$.RspCode").value("02"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders WHERE customer_id=?", Long.class, fixture.owner())).isEqualTo(1);
        // Raw provider detail never reaches the buyer.
        String view = mvc.perform(get("/api/me/checkout/payments/" + id).header("Authorization", token)).andReturn().getResponse().getContentAsString();
        assertThat(view).doesNotContain("vnp_").doesNotContain("SecureHash").doesNotContain(ref);
    }

    @Test
    void anotherBuyer_shouldGetNotFoundForAPaymentIdAndCannotReplayTheKey() throws Exception {
        long id = json.readTree(mvc.perform(checkout("Http_iso_key_0000000001", vnpay, null)).andReturn().getResponse().getContentAsString())
                .get("paymentId").longValue();
        String name = "other-" + UUID.randomUUID();
        long other = users.createVerifiedAccount(name + "@example.test", passwords.encode("Password 123"), Instant.now());
        String otherToken = mvc.perform(post("/api/auth/login").contentType("application/json")
                .content(json.writeValueAsString(Map.of("identifier", name, "password", "Password 123"))))
                .andExpect(status().isOk()).andReturn().getResponse().getHeader("Authorization");
        mvc.perform(get("/api/me/checkout/payments/" + id).header("Authorization", otherToken)).andExpect(status().isNotFound())
                .andExpect(header().string("Cache-Control", "private, no-store"));
        // The same key from another buyer is an independent attempt (their cart is empty), never the first buyer's session.
        var body = mvc.perform(post("/api/me/cart/checkout").header("Authorization", otherToken).header("Idempotency-Key", "Http_iso_key_0000000001")
                .contentType("application/json").content(json.writeValueAsString(Map.of("addressId", fixture.address(), "paymentMethodId", vnpay))))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("paymentUrl");
    }
}

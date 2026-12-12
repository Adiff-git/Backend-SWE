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

/** T015 / V01 / V04 / V05 / V06: same-key replays across methods, changed requests, amount boundaries and COD compatibility. */
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "checkout.vnpay.enabled=true", "checkout.vnpay.tmn-code=TESTCODE", "checkout.vnpay.hash-secret=test-secret",
        "checkout.vnpay.return-url=https://shop.example.test/payment/return",
        "checkout.vnpay.ipn-url=https://shop.example.test/api/payments/vnpay/ipn",
        "checkout.payment.callback-rate-limit=0"})
class VnpayCheckoutReplayIT extends CheckoutIntegrationSupport {
    private static final long PAYABLE = 32_000;
    @Autowired MockMvc mvc;
    @Autowired PasswordEncoder passwords;
    @Autowired JsonMapper json;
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

    private MockHttpServletRequestBuilder withNote(String key, long method, String note, Object points) {
        Map<String, Object> body = new java.util.HashMap<>(Map.of("addressId", fixture.address(), "paymentMethodId", method));
        if (note != null) body.put("note", note);
        if (points != null) body.put("pointsToUse", points);
        return post("/api/me/cart/checkout").header("Authorization", token).header("Idempotency-Key", key)
                .contentType("application/json").content(json.writeValueAsString(body));
    }

    @Test
    void codReceipt_shouldReplayExactlyAndAnyChangedRequestUnderTheKeyShouldConflict() throws Exception {
        var first = mvc.perform(withNote("Replay_cod_key_0000001", 1L, "Call first", null)).andExpect(status().isCreated()).andReturn().getResponse();
        var replay = mvc.perform(withNote("Replay_cod_key_0000001", 1L, "Call first", null)).andExpect(status().isCreated()).andReturn().getResponse();
        assertThat(json.readTree(replay.getContentAsString())).isEqualTo(json.readTree(first.getContentAsString()));
        assertThat(replay.getHeader("Location")).isEqualTo(first.getHeader("Location"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders WHERE customer_id=?", Long.class, fixture.owner())).isEqualTo(1);

        mvc.perform(withNote("Replay_cod_key_0000001", vnpay, "Call first", null)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CHECKOUT_KEY_CONFLICT")); // a method change is never a new attempt
        mvc.perform(withNote("Replay_cod_key_0000001", 1L, "Call later", null)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CHECKOUT_KEY_CONFLICT"));
        mvc.perform(withNote("Replay_cod_key_0000001", 1L, "Call first", 1_000)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CHECKOUT_KEY_CONFLICT"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders WHERE customer_id=?", Long.class, fixture.owner())).isEqualTo(1);
    }

    @Test
    void vnpaySession_shouldReplayExactlyAndRejectOtherChanges() throws Exception {
        mvc.perform(withNote("Replay_vnp_key_0000001", vnpay, "  Leave at door  ", null)).andExpect(status().isAccepted());
        mvc.perform(withNote("Replay_vnp_key_0000001", vnpay, "  Leave at door  ", null)).andExpect(status().isAccepted()); // exact replay
        mvc.perform(withNote("Replay_vnp_key_0000001", 1L, "  Leave at door  ", null)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CHECKOUT_KEY_CONFLICT"));
        mvc.perform(withNote("Replay_vnp_key_0000001", vnpay, "Other note", null)).andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM checkout_payment_sessions s JOIN checkout_requests c ON c.id=s.checkout_request_id "
                + "WHERE s.user_id=? AND c.idempotency_key='Replay_vnp_key_0000001'", Long.class, fixture.owner())).isEqualTo(1);
    }

    @Test
    void vnpayAmountBoundariesAfterPoints_shouldAcceptExactlyTheMinimumAndRejectBelowIt() throws Exception {
        jdbc.update("UPDATE users SET points=40000 WHERE id=?", fixture.owner());
        // The payable total is 32,000, so 27,000 points leave exactly the 5,000 minimum and 27,001 leave 4,999.
        mvc.perform(withNote("Bound_below_key_00001", vnpay, null, 27_001)).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("VNPAY_AMOUNT_OUT_OF_RANGE"));
        assertThat(jdbc.queryForObject("SELECT points FROM users WHERE id=?", Long.class, fixture.owner())).isEqualTo(40_000); // nothing was spent
        mvc.perform(withNote("Bound_below_key_00001", vnpay, null, 27_000)).andExpect(status().isAccepted()) // the key stays reusable
                .andExpect(jsonPath("$.amountVnd").value(5_000)).andExpect(jsonPath("$.pointsUsedVnd").value(27_000));
        assertThat(jdbc.queryForObject("SELECT points FROM users WHERE id=?", Long.class, fixture.owner())).isEqualTo(13_000);
    }

    @Test
    void pointsAboveTheBalanceOrTotal_shouldBeRejectedForEitherMethodWithoutSideEffects() throws Exception {
        jdbc.update("UPDATE users SET points=1000 WHERE id=?", fixture.owner());
        mvc.perform(withNote("Points_over_key_000001", 1L, null, 2_000)).andExpect(status().is4xxClientError());
        mvc.perform(withNote("Points_over_key_000002", vnpay, null, 2_000)).andExpect(status().is4xxClientError());
        mvc.perform(withNote("Points_over_key_000003", 1L, null, -5)).andExpect(status().is4xxClientError());
        assertThat(jdbc.queryForObject("SELECT points FROM users WHERE id=?", Long.class, fixture.owner())).isEqualTo(1_000);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM checkout_requests WHERE user_id=? AND idempotency_key LIKE 'Points_over%'", Long.class, fixture.owner())).isZero();
        mvc.perform(withNote("Points_over_key_000001", 1L, null, 1_000)).andExpect(status().isCreated()); // the key was never burned
    }
}

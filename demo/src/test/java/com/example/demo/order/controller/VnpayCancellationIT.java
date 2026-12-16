package com.example.demo.order.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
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

/** T032 / T033: buyer cancellation requests and admin decisions for paid orders, refunded to points only. */
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "checkout.vnpay.enabled=true", "checkout.vnpay.tmn-code=TESTCODE", "checkout.vnpay.hash-secret=test-secret",
        "checkout.vnpay.return-url=https://shop.example.test/payment/return",
        "checkout.vnpay.ipn-url=https://shop.example.test/api/payments/vnpay/ipn"})
class VnpayCancellationIT extends CheckoutIntegrationSupport {
    private static final long PAYABLE = 32_000;
    @Autowired MockMvc mvc;
    @Autowired PasswordEncoder passwords;
    @Autowired JsonMapper json;
    @Autowired com.example.demo.user.service.UserService users;
    private String admin;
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

    private long paidOrder(String key) throws Exception {
        long id = json.readTree(mvc.perform(checkout(key, vnpay, null)).andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString())
                .get("paymentId").longValue();
        String ref = jdbc.queryForObject("SELECT txn_ref FROM checkout_payment_sessions WHERE id=?", String.class, id);
        mvc.perform(callback("/api/payments/vnpay/ipn", signed(ref, "00", "00", PAYABLE * 100, Instant.now().minusSeconds(20), true)))
                .andExpect(jsonPath("$.RspCode").value("00"));
        return jdbc.queryForObject("SELECT id FROM orders WHERE customer_id=?", Long.class, fixture.owner());
    }

    private String adminToken() throws Exception {
        String name = "admin-" + UUID.randomUUID();
        long id = users.createVerifiedAccount(name + "@example.test", passwords.encode("Password 123"), Instant.now());
        jdbc.update("INSERT INTO roles(name) VALUES ('ADMIN') ON CONFLICT(name) DO NOTHING");
        jdbc.update("INSERT INTO user_roles(user_id,role_id) SELECT ?,id FROM roles WHERE name='ADMIN'", id);
        return mvc.perform(post("/api/auth/login").contentType("application/json")
                .content(json.writeValueAsString(Map.of("identifier", name, "password", "Password 123"))))
                .andExpect(status().isOk()).andReturn().getResponse().getHeader("Authorization");
    }

    private MockHttpServletRequestBuilder cancel(long order, String reason) {
        var request = post("/api/me/orders/" + order + "/cancel").header("Authorization", token);
        return reason == null ? request : request.contentType("application/json").content(json.writeValueAsString(Map.of("reason", reason)));
    }

    private long balance() { return jdbc.queryForObject("SELECT points FROM users WHERE id=?", Long.class, fixture.owner()); }

    @Test
    void paidOrderCancellation_shouldStayConfirmedUntilApprovedThenCreditPointsOnceAndReleaseStock() throws Exception {
        long order = paidOrder("Cancel_flow_key_000001");
        long before = balance();
        mvc.perform(cancel(order, null)).andExpect(status().isBadRequest());

        var opened = json.readTree(mvc.perform(cancel(order, "Changed my mind")).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.state").value("REQUESTED")).andExpect(jsonPath("$.decidedByAdminId").doesNotExist())
                .andReturn().getResponse().getContentAsString());
        long request = opened.get("id").longValue();
        mvc.perform(cancel(order, "Changed my mind")).andExpect(status().isAccepted()).andExpect(jsonPath("$.id").value(request));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM order_cancellation_requests WHERE user_id=?", Long.class, fixture.owner())).isEqualTo(1);
        mvc.perform(get("/api/me/orders/" + order).header("Authorization", token)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED")).andExpect(jsonPath("$.cancellationRequest.state").value("REQUESTED"));

        admin = adminToken();
        mvc.perform(post("/api/admin/order-cancellation-requests/" + request + "/approve").header("Authorization", token)).andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/order-cancellation-requests?status=REQUESTED").header("Authorization", admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1));
        mvc.perform(patch("/api/admin/orders/" + order + "/status").header("Authorization", admin).contentType("application/json")
                .content("{\"status\":\"CANCELLED\"}")).andExpect(status().isBadRequest());
        mvc.perform(patch("/api/admin/orders/" + order + "/status").header("Authorization", admin).contentType("application/json")
                .content("{\"status\":\"SHIPPING\"}")).andExpect(status().isConflict());
        mvc.perform(patch("/api/admin/orders/" + order + "/status").header("Authorization", admin).contentType("application/json")
                .content("{\"status\":\"COMPLETED\"}")).andExpect(status().isConflict());

        mvc.perform(post("/api/admin/order-cancellation-requests/" + request + "/approve").header("Authorization", admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$.state").value("REFUNDED")).andExpect(jsonPath("$.creditedVnd").value(PAYABLE));
        mvc.perform(post("/api/admin/order-cancellation-requests/" + request + "/approve").header("Authorization", admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$.state").value("REFUNDED"));
        assertThat(balance()).isEqualTo(before + PAYABLE);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM point_ledger WHERE entry_type='ORDER_REFUND' AND order_id=?", Long.class, order)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM orders WHERE id=?", String.class, order)).isEqualTo("CANCELLED");

        mvc.perform(get("/api/me/orders/" + order).header("Authorization", token)).andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.creditedVnd").value(PAYABLE)).andExpect(jsonPath("$.cancellationRequest.state").value("REFUNDED"));
        mvc.perform(cancel(order, "again")).andExpect(status().isOk()).andExpect(jsonPath("$.state").value("REFUNDED"));
        assertThat(balance()).isEqualTo(before + PAYABLE);
        mvc.perform(post("/api/admin/order-cancellation-requests/" + request + "/reject").header("Authorization", admin)).andExpect(status().isConflict());
    }

    @Test
    void rejection_shouldLiftThePauseAndAllowALaterRequest() throws Exception {
        long order = paidOrder("Cancel_reject_key_00001");
        long request = json.readTree(mvc.perform(cancel(order, "Too slow")).andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString())
                .get("id").longValue();
        admin = adminToken();
        mvc.perform(post("/api/admin/order-cancellation-requests/" + request + "/reject").header("Authorization", admin)
                .contentType("application/json").content("{\"reason\":\"Bad\\u0000Null\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_ORDER_REQUEST"));
        mvc.perform(post("/api/admin/order-cancellation-requests/" + request + "/reject").header("Authorization", admin)
                .contentType("application/json").content("{\"reason\":\"Already packed\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.state").value("REJECTED")).andExpect(jsonPath("$.rejectionReason").value("Already packed"));
        mvc.perform(post("/api/admin/order-cancellation-requests/" + request + "/reject").header("Authorization", admin)).andExpect(status().isOk());
        mvc.perform(post("/api/admin/order-cancellation-requests/" + request + "/approve").header("Authorization", admin)).andExpect(status().isConflict());
        assertThat(balance()).isZero();

        mvc.perform(cancel(order, "Second try")).andExpect(status().isAccepted());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM order_cancellation_requests WHERE user_id=?", Long.class, fixture.owner())).isEqualTo(2);
    }

    @Test
    void missingOrForeignOrder_shouldBe404AndCodStillCancelsImmediately() throws Exception {
        mvc.perform(cancel(987654, "x")).andExpect(status().isNotFound());
        mvc.perform(get("/api/admin/order-cancellation-requests/99999").header("Authorization", adminToken())).andExpect(status().isNotFound());
        mvc.perform(post("/api/me/cart/checkout").header("Authorization", token).header("Idempotency-Key", "Cancel_cod_key_0000001")
                .contentType("application/json").content(json.writeValueAsString(Map.of("addressId", fixture.address(), "paymentMethodId", 1L))))
                .andExpect(status().isCreated());
        long cod = jdbc.queryForObject("SELECT id FROM orders WHERE customer_id=?", Long.class, fixture.owner());
        mvc.perform(cancel(cod, "No longer needed")).andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("SELECT status FROM orders WHERE id=?", String.class, cod)).isEqualTo("CANCELLED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM order_cancellation_requests WHERE user_id=?", Long.class, fixture.owner())).isZero();
    }

    @Test
    void adminDirectVnpayCancellation_shouldRefundPointsRecordAdminAndSynchronizeOpenRequest() throws Exception {
        long orderWithRequest = paidOrder("Admin_direct_vnpay_01");
        long before = balance();
        long reqId = json.readTree(mvc.perform(cancel(orderWithRequest, "Buyer asked first"))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString()).get("id").longValue();
        admin = adminToken();

        mvc.perform(patch("/api/admin/orders/" + orderWithRequest + "/status").header("Authorization", admin)
                .contentType("application/json").content("{\"status\":\"CANCELLED\",\"reason\":\"Stock damaged\"}"))
                .andExpect(status().isNoContent());
        // Idempotent replay
        mvc.perform(patch("/api/admin/orders/" + orderWithRequest + "/status").header("Authorization", admin)
                .contentType("application/json").content("{\"status\":\"CANCELLED\",\"reason\":\"Stock damaged\"}"))
                .andExpect(status().isNoContent());

        assertThat(balance()).isEqualTo(before + PAYABLE);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM point_ledger WHERE entry_type='ORDER_REFUND' AND order_id=?",
                Long.class, orderWithRequest)).isOne();
        assertThat(jdbc.queryForObject("SELECT admin_id FROM point_ledger WHERE entry_type='ORDER_REFUND' AND order_id=?",
                Long.class, orderWithRequest)).isNotNull();
        mvc.perform(get("/api/admin/order-cancellation-requests/" + reqId).header("Authorization", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("REFUNDED"))
                .andExpect(jsonPath("$.creditedVnd").value(PAYABLE));
        mvc.perform(post("/api/admin/order-cancellation-requests/" + reqId + "/reject").header("Authorization", admin))
                .andExpect(status().isConflict());
    }

    @Test
    void adminDirectVnpayCancellationWithoutBuyerRequest_shouldRefundPointsAndExposeCreditedAmount() throws Exception {
        long directOrder = paidOrder("Admin_direct_vnpay_02");
        long balanceBefore = balance();
        admin = adminToken();

        mvc.perform(patch("/api/admin/orders/" + directOrder + "/status").header("Authorization", admin)
                .contentType("application/json").content("{\"status\":\"CANCELLED\",\"reason\":\"Unreachable recipient\"}"))
                .andExpect(status().isNoContent());
        assertThat(balance()).isEqualTo(balanceBefore + PAYABLE);
        mvc.perform(get("/api/me/orders/" + directOrder).header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.creditedVnd").value(PAYABLE));
    }

    @Test
    void adminVnpayShippingTransition_shouldBlockSubsequentDirectCancellation() throws Exception {
        long shippedOrder = paidOrder("Admin_direct_vnpay_03");
        admin = adminToken();

        mvc.perform(patch("/api/admin/orders/" + shippedOrder + "/status").header("Authorization", admin)
                .contentType("application/json").content("{\"status\":\"SHIPPING\"}"))
                .andExpect(status().isNoContent());
        mvc.perform(patch("/api/admin/orders/" + shippedOrder + "/status").header("Authorization", admin)
                .contentType("application/json").content("{\"status\":\"CANCELLED\",\"reason\":\"Too late\"}"))
                .andExpect(status().isConflict());
        mvc.perform(patch("/api/admin/orders/" + shippedOrder + "/status").header("Authorization", admin)
                .contentType("application/json").content("{\"status\":\"COMPLETED\"}"))
                .andExpect(status().isNoContent());
    }
}

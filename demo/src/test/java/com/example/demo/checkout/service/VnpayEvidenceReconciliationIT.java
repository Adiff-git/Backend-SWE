package com.example.demo.checkout.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;

import com.example.demo.checkout.dto.request.CheckoutRequest;
import com.example.demo.checkout.payment.VnpayClient;
import com.example.demo.checkout.payment.VnpayClient.QueryOutcome;
import com.example.demo.checkout.payment.VnpayClient.QueryResult;
import com.example.demo.checkout.payment.repository.PaymentSessionRepository;
import com.example.demo.checkout.payment.service.PaymentReconciliationService;
import com.example.demo.checkout.payment.service.VnpayEvidenceService;
import com.example.demo.config.CheckoutIntegrationSupport;
import com.example.demo.fixture.checkout.VnpayPaymentFixtures;
import com.example.demo.points.service.PointWalletService;
import java.math.BigDecimal;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** T026 / T027: signed IPN ingestion, provider queries, backoff and the hold-limit and follow-up schedule. */
@TestPropertySource(properties = {
        "checkout.vnpay.enabled=true", "checkout.vnpay.tmn-code=TESTCODE", "checkout.vnpay.hash-secret=test-secret",
        "checkout.vnpay.return-url=https://shop.example.test/payment/return",
        "checkout.vnpay.ipn-url=https://shop.example.test/api/payments/vnpay/ipn"})
class VnpayEvidenceReconciliationIT extends CheckoutIntegrationSupport {
    private static final long PAYABLE = 32_000;
    @Autowired CheckoutService checkout;
    @Autowired VnpayEvidenceService evidence;
    @Autowired PaymentReconciliationService reconciliation;
    @Autowired PaymentSessionRepository sessions;
    @Autowired PointWalletService wallet;
    @MockitoSpyBean VnpayClient client;
    private long vnpay;

    @BeforeEach void enable() {
        jdbc.update("UPDATE payment_methods SET active=TRUE WHERE code='VNPAY'");
        vnpay = jdbc.queryForObject("SELECT id FROM payment_methods WHERE code='VNPAY'", Long.class);
    }

    @AfterEach void clean() {
        jdbc.update("UPDATE payment_methods SET active=FALSE WHERE code='VNPAY'");
        jdbc.execute("TRUNCATE users CASCADE");
    }

    private long admit(String key, long points) {
        if (points > 0) wallet.creditPayment(fixture.owner(), points, VnpayPaymentFixtures.session(jdbc, fixture.owner()));
        return checkout.place(fixture.owner(), key, new CheckoutRequest(fixture.address(), vnpay, null,
                points == 0 ? null : BigDecimal.valueOf(points))).session().paymentId();
    }

    private void deadlines(long session, long expiresInSeconds, long holdLimitInSeconds) {
        Instant now = Instant.now();
        jdbc.update("UPDATE checkout_payment_sessions SET quoted_at=?, expires_at=?, hold_until=? WHERE id=?",
                Timestamp.from(now.minusSeconds(7200)), Timestamp.from(now.plusSeconds(expiresInSeconds)),
                Timestamp.from(now.plusSeconds(holdLimitInSeconds)), session);
    }

    private void dueNow() { jdbc.update("UPDATE checkout_payment_jobs SET run_at=? WHERE state='SCHEDULED'", Timestamp.from(Instant.now().minusSeconds(1))); }

    private String state(long session) { return jdbc.queryForObject("SELECT state FROM checkout_payment_sessions WHERE id=?", String.class, session); }

    /** A callback signed the way VNPAY signs it: sorted, form-encoded, HMAC-SHA512. */
    private Map<String, String> ipn(long session, String code, String status, long wireAmount, Instant payDate, String number, boolean validSignature) {
        var row = sessions.findById(session).orElseThrow();
        Map<String, String> p = new TreeMap<>();
        p.put("vnp_TmnCode", "TESTCODE");
        p.put("vnp_TxnRef", row.txnRef());
        p.put("vnp_Amount", Long.toString(wireAmount));
        p.put("vnp_ResponseCode", code);
        p.put("vnp_TransactionStatus", status);
        p.put("vnp_TransactionNo", number);
        p.put("vnp_BankCode", "NCB");
        if (payDate != null) p.put("vnp_PayDate", VnpayClient.format(payDate));
        p.put("vnp_SecureHash", validSignature ? sign(p) : "0".repeat(128));
        return p;
    }

    private static String sign(Map<String, String> sorted) {
        try {
            String data = sorted.entrySet().stream().map(e -> e.getKey() + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.US_ASCII))
                    .collect(Collectors.joining("&"));
            Mac mac = Mac.getInstance("HmacSHA512");
            mac.init(new SecretKeySpec("test-secret".getBytes(StandardCharsets.UTF_8), "HmacSHA512"));
            return java.util.HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.GeneralSecurityException e) { throw new IllegalStateException(e); }
    }

    @Test
    void signedCaptureIpn_shouldCreateTheOrderAcknowledgeOnceAndIgnoreDuplicates() {
        long session = admit("Ipn_capture_key_00001", 0);
        var params = ipn(session, "00", "00", (PAYABLE) * 100, Instant.now().minusSeconds(30), "NO1", true);

        assertThat(evidence.ingestIpn(params)).isEqualTo(new VnpayEvidenceService.Ack("00", "Confirm Success"));
        assertThat(state(session)).isEqualTo("ORDER_CREATED");
        assertThat(evidence.ingestIpn(params)).isEqualTo(new VnpayEvidenceService.Ack("02", "Order already confirmed"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders", Long.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM checkout_payment_evidence WHERE session_id=?", Long.class, session)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT provider_transaction_no FROM checkout_payment_sessions WHERE id=?", String.class, session)).isEqualTo("NO1");
        assertThat(jdbc.queryForObject("SELECT paid_at IS NOT NULL FROM checkout_payment_sessions WHERE id=?", Boolean.class, session)).isTrue();
    }

    @Test
    void invalidSignatureUnknownReferenceAndWrongAmount_shouldChangeNothing() {
        long session = admit("Ipn_invalid_key_00001", 0);
        assertThat(evidence.ingestIpn(ipn(session, "00", "00", PAYABLE * 100, Instant.now(), "NO2", false)).code()).isEqualTo("97");
        assertThat(evidence.ingestIpn(ipn(session, "00", "00", (PAYABLE - 1) * 100, Instant.now(), "NO2", true)).code()).isEqualTo("04");
        var unknown = ipn(session, "00", "00", PAYABLE * 100, Instant.now(), "NO2", true);
        unknown.put("vnp_TxnRef", "Vunknown");
        unknown.remove("vnp_SecureHash");
        unknown.put("vnp_SecureHash", sign(new TreeMap<>(unknown)));
        assertThat(evidence.ingestIpn(unknown).code()).isEqualTo("01");
        assertThat(state(session)).isEqualTo("AWAITING_PAYMENT");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM checkout_payment_evidence WHERE outcome='CAPTURED'", Long.class)).isZero();
    }

    @Test
    void returnUrl_shouldVerifyAndReportButNeverChangeState() {
        long session = admit("Ipn_return_key_000001", 0);
        var params = ipn(session, "00", "00", PAYABLE * 100, Instant.now(), "NO3", true);
        var view = evidence.returnView(params);
        assertThat(view).isPresent();
        assertThat(view.get().status()).isEqualTo("AWAITING_PAYMENT");
        assertThat(evidence.returnView(ipn(session, "00", "00", PAYABLE * 100, Instant.now(), "NO3", false))).isEmpty();
        assertThat(state(session)).isEqualTo("AWAITING_PAYMENT");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM checkout_payment_evidence", Long.class)).isZero();
    }

    @Test
    void failedIpnThenExpiry_shouldReleaseOnlyAtTheDeadline() {
        long session = admit("Ipn_failed_key_000001", 2_000);
        assertThat(evidence.ingestIpn(ipn(session, "24", "02", PAYABLE * 100 - 200_000, null, "NO4", true)).code()).isEqualTo("00");
        assertThat(state(session)).isEqualTo("AWAITING_PAYMENT"); // the buyer may still retry before the deadline
        deadlines(session, -1, 3000);
        dueNow();
        assertThat(reconciliation.runDue("w1", 10)).isEqualTo(1);
        assertThat(state(session)).isEqualTo("FAILED");
        assertThat(wallet.balance(fixture.owner())).isEqualTo(2_000);
        assertThat(jdbc.queryForObject("SELECT state FROM checkout_payment_jobs WHERE job_type='EXPIRY_CHECK'", String.class)).isEqualTo("DONE");
    }

    @Test
    void providerQueryAtExpiry_shouldFindAnOnTimeCaptureWithoutAnyIpn() {
        long session = admit("Query_capture_key_0001", 0);
        deadlines(session, -1, 3000);
        dueNow();
        doReturn(new QueryResult(QueryOutcome.CAPTURED, "00", "00", sessions.findById(session).orElseThrow().txnRef(), PAYABLE,
                Instant.now().minusSeconds(120), "NOQ1")).when(client).query(anyString(), anyString(), anyLong());

        assertThat(reconciliation.runDue("w1", 10)).isEqualTo(1);
        assertThat(state(session)).isEqualTo("ORDER_CREATED");
        assertThat(jdbc.queryForObject("SELECT source FROM checkout_payment_evidence WHERE session_id=?", String.class, session)).isEqualTo("QUERYDR");
    }

    @Test
    void unresolvedQueries_shouldBackOffWithDoublingDelaysCappedAtFiveMinutes() {
        long session = admit("Query_backoff_key_001", 0);
        deadlines(session, -1, 3000);
        doReturn(new QueryResult(QueryOutcome.UNAVAILABLE, null, null, null, null, null, null)).when(client).query(anyString(), anyString(), anyLong());
        long[] expected = {30, 60, 120, 240, 300, 300};
        for (long delay : expected) {
            dueNow();
            Instant before = Instant.now();
            assertThat(reconciliation.runDue("w1", 10)).isGreaterThanOrEqualTo(1);
            Instant next = jdbc.queryForObject("SELECT run_at FROM checkout_payment_jobs WHERE job_type='EXPIRY_CHECK' AND state='SCHEDULED'",
                    Timestamp.class).toInstant();
            assertThat(java.time.Duration.between(before, next).toSeconds()).isBetween(delay - 2, delay + 2);
        }
        assertThat(state(session)).isEqualTo("RECONCILING");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM checkout_holds WHERE state='ACTIVE'", Long.class)).isPositive();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM checkout_payment_jobs WHERE job_type='FINAL_CHECK'", Long.class)).isEqualTo(1);
    }

    @Test
    void finalCheckAtTheHoldLimit_shouldReleaseOpenReviewAndKeepFollowingUpUntilACaptureIsCredited() {
        long session = admit("Query_limit_key_00001", 2_000);
        deadlines(session, -600, -1); // both the deadline and the hold limit have passed
        doReturn(new QueryResult(QueryOutcome.UNAVAILABLE, null, null, null, null, null, null)).when(client).query(anyString(), anyString(), anyLong());
        jdbc.update("INSERT INTO checkout_payment_jobs(session_id,job_type,run_at,created_at,updated_at) VALUES (?,?,?,?,?)", session, "FINAL_CHECK",
                Timestamp.from(Instant.now().minusSeconds(5)), Timestamp.from(Instant.now()), Timestamp.from(Instant.now()));
        dueNow();
        reconciliation.runDue("w1", 10); // the final check also lets the expiry check run once

        assertThat(state(session)).isEqualTo("PAYMENT_REVIEW");
        assertThat(jdbc.queryForObject("SELECT review_state FROM checkout_payment_sessions WHERE id=?", String.class, session)).isEqualTo("OPEN");
        assertThat(wallet.balance(fixture.owner())).isEqualTo(2_000);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM checkout_payment_jobs WHERE job_type='RELEASE_FOLLOW_UP' AND state='SCHEDULED'", Long.class)).isEqualTo(1);

        // Hourly follow-up: the provider now confirms an old capture, which is credited to points.
        jdbc.update("UPDATE checkout_payment_jobs SET run_at=? WHERE job_type='RELEASE_FOLLOW_UP'", Timestamp.from(Instant.now().minusSeconds(1)));
        doReturn(new QueryResult(QueryOutcome.CAPTURED, "00", "00", sessions.findById(session).orElseThrow().txnRef(), PAYABLE - 2_000,
                Instant.now().minusSeconds(3000), "NOQ2")).when(client).query(anyString(), anyString(), anyLong());
        reconciliation.runDue("w1", 10);
        assertThat(state(session)).isEqualTo("RECOVERY_CREDITED");
        assertThat(wallet.balance(fixture.owner())).isEqualTo(PAYABLE);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders", Long.class)).isZero();
    }
}

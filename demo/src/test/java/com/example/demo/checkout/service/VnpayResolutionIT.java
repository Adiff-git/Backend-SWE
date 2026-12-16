package com.example.demo.checkout.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.demo.checkout.dto.request.CheckoutRequest;
import com.example.demo.checkout.payment.repository.PaymentSessionRepository;
import com.example.demo.checkout.payment.service.CheckoutPaymentService;
import com.example.demo.checkout.payment.service.CheckoutPaymentService.Resolution;
import com.example.demo.config.CheckoutIntegrationSupport;
import com.example.demo.fixture.checkout.VnpayPaymentFixtures;
import com.example.demo.points.service.PointWalletService;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/** T028: the locked payment decisions, driven by recorded evidence and session deadlines. */
@TestPropertySource(properties = {
        "checkout.vnpay.enabled=true", "checkout.vnpay.tmn-code=TESTCODE", "checkout.vnpay.hash-secret=test-secret",
        "checkout.vnpay.return-url=https://shop.example.test/payment/return",
        "checkout.vnpay.ipn-url=https://shop.example.test/api/payments/vnpay/ipn"})
class VnpayResolutionIT extends CheckoutIntegrationSupport {
    private static final long PAYABLE = 32_000;
    @Autowired CheckoutService checkout;
    @Autowired CheckoutPaymentService payments;
    @Autowired PaymentSessionRepository sessions;
    @Autowired PointWalletService wallet;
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

    /** Moves the session's clock: the deadline and the hold limit relative to now. */
    private void deadlines(long session, long expiresInSeconds, long holdLimitInSeconds) {
        Instant now = Instant.now();
        jdbc.update("UPDATE checkout_payment_sessions SET quoted_at=?, expires_at=?, hold_until=? WHERE id=?",
                Timestamp.from(now.minusSeconds(7200)), Timestamp.from(now.plusSeconds(expiresInSeconds)),
                Timestamp.from(now.plusSeconds(holdLimitInSeconds)), session);
    }

    private void evidence(long session, String outcome, Instant payDate, String code, String number) {
        var row = sessions.findById(session).orElseThrow();
        sessions.insertEvidence(session, row.txnRef(), "IPN", "t-" + session + "-" + outcome + "-" + number, code, null, number,
                row.cashPayableVnd() * 100, outcome, payDate, null, null, "{}", Instant.now());
    }

    private String state(long session) {
        return jdbc.queryForObject("SELECT state FROM checkout_payment_sessions WHERE id=?", String.class, session);
    }

    @Test
    void onTimeCapture_shouldCreateOneConfirmedOrderEvenWhenReportedAfterTheDeadline() {
        long session = admit("Resolve_ontime_key_01", 2_000);
        long variantStock = jdbc.queryForObject("SELECT reserved FROM inventory_balances ORDER BY id LIMIT 1", Long.class);
        deadlines(session, -60, 3000); // the deadline has passed, the hold limit has not
        evidence(session, "CAPTURED", Instant.now().minusSeconds(120), "00", "T1");

        assertThat(payments.resolve(session, false)).isEqualTo(Resolution.ORDER_CREATED);
        assertThat(payments.resolve(session, false)).isEqualTo(Resolution.UNCHANGED); // replay is harmless

        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders", Long.class)).isEqualTo(1);
        var order = jdbc.queryForMap("SELECT status,points_used_vnd,cash_payable_vnd::bigint AS cash,payable_total::bigint AS total, placed_at "
                + "FROM orders");
        assertThat(order).containsEntry("status", "CONFIRMED").containsEntry("points_used_vnd", 2_000L)
                .containsEntry("cash", PAYABLE - 2_000).containsEntry("total", PAYABLE);
        assertThat(state(session)).isEqualTo("ORDER_CREATED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM checkout_holds WHERE session_id=? AND state='CONVERTED'", Long.class, session)).isPositive();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM checkout_holds WHERE state='ACTIVE'", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT reserved FROM inventory_balances ORDER BY id LIMIT 1", Long.class)).isGreaterThan(variantStock);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cart_items WHERE id=?", Long.class, fixture.item())).isZero();
        assertThat(jdbc.queryForObject("SELECT receipt_version FROM checkout_receipts", Integer.class)).isEqualTo(5);
        assertThat(wallet.balance(fixture.owner())).isZero(); // the held points stay spent
        assertThat(jdbc.queryForObject("SELECT count(*) FROM point_ledger WHERE payment_session_id=? AND entry_type IN ('HOLD_RELEASE','PAYMENT_CREDIT')", Long.class, session)).isZero();
        // The key now replays the finished session, not a second order.
        var replay = checkout.place(fixture.owner(), "Resolve_ontime_key_01", new CheckoutRequest(fixture.address(), vnpay, null,
                BigDecimal.valueOf(2_000))).session();
        assertThat(replay.status()).isEqualTo("ORDER_CREATED");
        assertThat(replay.orderId()).isEqualTo(jdbc.queryForObject("SELECT id FROM orders", Long.class));
        assertThat(replay.paymentUrl()).isNull();
    }

    @Test
    void captureAtOrAfterTheDeadline_shouldCreditPointsAndCreateNoOrder() {
        long session = admit("Resolve_late_key_0001", 2_000);
        deadlines(session, -60, 3000);
        Instant expires = jdbc.queryForObject("SELECT expires_at FROM checkout_payment_sessions WHERE id=?", Timestamp.class, session).toInstant();
        evidence(session, "CAPTURED", expires, "00", "T2"); // exactly at the deadline is late

        assertThat(payments.resolve(session, false)).isEqualTo(Resolution.RECOVERY_CREDITED);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders", Long.class)).isZero();
        assertThat(wallet.balance(fixture.owner())).isEqualTo(2_000 + (PAYABLE - 2_000)); // held points back plus captured cash
        assertThat(jdbc.queryForObject("SELECT count(*) FROM point_ledger WHERE entry_type='PAYMENT_CREDIT' AND payment_session_id=?",
                Long.class, session)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT credited_at IS NOT NULL FROM checkout_payment_sessions WHERE id=?", Boolean.class, session)).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM checkout_holds WHERE state='ACTIVE'", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cart_items WHERE id=?", Long.class, fixture.item())).isEqualTo(1);
        assertThat(payments.resolve(session, true)).isEqualTo(Resolution.UNCHANGED); // never credited twice
        assertThat(wallet.balance(fixture.owner())).isEqualTo(PAYABLE);
    }

    @Test
    void provenNoCapture_shouldReleaseHoldsAndPointsOnceTheDeadlinePassed_andALaterCaptureIsCredited() {
        long session = admit("Resolve_failed_key_01", 2_000);
        evidence(session, "NO_CAPTURE", null, "24", "T3");
        deadlines(session, 600, 3000);
        assertThat(payments.resolve(session, false)).isEqualTo(Resolution.UNCHANGED); // still payable before the deadline
        deadlines(session, -1, 3000);

        assertThat(payments.resolve(session, false)).isEqualTo(Resolution.FAILED);
        assertThat(wallet.balance(fixture.owner())).isEqualTo(2_000);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM checkout_holds WHERE state='ACTIVE'", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cart_items WHERE id=?", Long.class, fixture.item())).isEqualTo(1);

        evidence(session, "CAPTURED", Instant.now().minusSeconds(3000), "00", "T4"); // arrives after the release
        assertThat(payments.resolve(session, false)).isEqualTo(Resolution.RECOVERY_CREDITED);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM point_ledger WHERE entry_type='HOLD_RELEASE' AND payment_session_id=?", Long.class, session)).isEqualTo(1);
        assertThat(wallet.balance(fixture.owner())).isEqualTo(2_000 + (PAYABLE - 2_000));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders", Long.class)).isZero();
    }

    @Test
    void unresolvedAtTheHoldLimit_shouldReleaseAndOpenReview_andUnknownCaptureTimingWaitsThenCredits() {
        long review = admit("Resolve_review_key_01", 0);
        deadlines(review, -600, -1);
        assertThat(payments.resolve(review, true)).isEqualTo(Resolution.PAYMENT_REVIEW);
        assertThat(jdbc.queryForObject("SELECT review_state FROM checkout_payment_sessions WHERE id=?", String.class, review)).isEqualTo("OPEN");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM checkout_holds WHERE state='ACTIVE'", Long.class)).isZero();

        // A new checkout on the freed cart; its capture has no payment time.
        long unknown = admit("Resolve_unknown_key_01", 0);
        evidence(unknown, "CAPTURED", null, "00", "T5");
        deadlines(unknown, 600, 3000);
        assertThat(payments.resolve(unknown, false)).isEqualTo(Resolution.RECONCILING); // waits while the holds are valid
        assertThat(state(unknown)).isEqualTo("RECONCILING");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM checkout_holds WHERE session_id=? AND state='ACTIVE'", Long.class, unknown)).isPositive();
        assertThat(payments.resolve(unknown, true)).isEqualTo(Resolution.RECOVERY_CREDITED);
        assertThat(wallet.balance(fixture.owner())).isEqualTo(PAYABLE);
    }

    @Test
    void passingTheDeadlineWithoutEvidence_shouldMoveToReconcilingWhileHoldsStay() {
        long session = admit("Resolve_recon_key_001", 0);
        deadlines(session, -1, 3000);
        assertThat(payments.resolve(session, false)).isEqualTo(Resolution.RECONCILING);
        assertThat(state(session)).isEqualTo("RECONCILING");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM checkout_holds WHERE state='ACTIVE'", Long.class)).isPositive();
    }
}

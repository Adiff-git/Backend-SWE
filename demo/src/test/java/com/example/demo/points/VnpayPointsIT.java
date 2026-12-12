package com.example.demo.points;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.demo.checkout.dto.request.CheckoutRequest;
import com.example.demo.checkout.payment.repository.PaymentSessionRepository;
import com.example.demo.checkout.payment.service.CheckoutPaymentService;
import com.example.demo.checkout.payment.service.CheckoutPaymentService.Resolution;
import com.example.demo.checkout.service.CheckoutService;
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

/** T019 / V21: points spending and holds for VNPAY checkouts, including release on every non-order ending. */
@TestPropertySource(properties = {
        "checkout.vnpay.enabled=true", "checkout.vnpay.tmn-code=TESTCODE", "checkout.vnpay.hash-secret=test-secret",
        "checkout.vnpay.return-url=https://shop.example.test/payment/return",
        "checkout.vnpay.ipn-url=https://shop.example.test/api/payments/vnpay/ipn"})
class VnpayPointsIT extends CheckoutIntegrationSupport {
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
        VnpayPaymentFixtures.clean(jdbc);
    }

    private void fund(long amount) { wallet.creditPayment(fixture.owner(), amount, VnpayPaymentFixtures.session(jdbc, fixture.owner())); }

    private long admit(String key, long points) {
        return checkout.place(fixture.owner(), key, new CheckoutRequest(fixture.address(), vnpay, null,
                points == 0 ? null : BigDecimal.valueOf(points))).session().paymentId();
    }

    private void deadlines(long session, long expiresInSeconds, long holdLimitInSeconds) {
        Instant now = Instant.now();
        jdbc.update("UPDATE checkout_payment_sessions SET quoted_at=?, expires_at=?, hold_until=? WHERE id=?",
                Timestamp.from(now.minusSeconds(7200)), Timestamp.from(now.plusSeconds(expiresInSeconds)), Timestamp.from(now.plusSeconds(holdLimitInSeconds)), session);
    }

    private long entries(long session, String type) {
        return jdbc.queryForObject("SELECT count(*) FROM point_ledger WHERE payment_session_id=? AND entry_type=?", Long.class, session, type);
    }

    @Test
    void partPayment_shouldHoldPointsAtAdmissionAndSendOnlyTheCashRemainderToTheProvider() {
        fund(10_000);
        var view = checkout.place(fixture.owner(), "Points_part_key_0001", new CheckoutRequest(fixture.address(), vnpay, null,
                BigDecimal.valueOf(10_000))).session();
        assertThat(view.totalVnd()).isEqualTo(PAYABLE);
        assertThat(view.pointsUsedVnd()).isEqualTo(10_000);
        assertThat(view.amountVnd()).isEqualTo(PAYABLE - 10_000);
        assertThat(view.paymentUrl()).contains("vnp_Amount=" + (PAYABLE - 10_000) * 100);
        assertThat(wallet.balance(fixture.owner())).isZero(); // held, not yet an order
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders", Long.class)).isZero();
    }

    @Test
    void fullCoverByPoints_shouldWorkForCodButBeRejectedForVnpayLeavingTheBalanceUntouched() {
        fund(PAYABLE);
        assertThatThrownBy(() -> admit("Points_full_key_0001", PAYABLE)).isInstanceOf(RuntimeException.class); // no cash left to send
        assertThat(wallet.balance(fixture.owner())).isEqualTo(PAYABLE);
        var receipt = checkout.checkout(fixture.owner(), "Points_full_key_0002", new CheckoutRequest(fixture.address(), 1L, null,
                BigDecimal.valueOf(PAYABLE)));
        assertThat(receipt.getOrder().getPayableTotal()).isNotNull();
        assertThat(wallet.balance(fixture.owner())).isZero();
    }

    @Test
    void noCaptureAtTheDeadline_shouldReturnTheHeldPointsOnceAndNeverCreditCash() {
        fund(10_000);
        long session = admit("Points_expire_key_01", 10_000);
        deadlines(session, -30, 3000);
        sessions.insertEvidence(session, sessions.findById(session).orElseThrow().txnRef(), "IPN", "nc-" + session, "24", null, "N1",
                (PAYABLE - 10_000) * 100, "NO_CAPTURE", null, null, null, "{}", Instant.now());

        assertThat(payments.resolve(session, false)).isIn(Resolution.EXPIRED, Resolution.FAILED);
        assertThat(wallet.balance(fixture.owner())).isEqualTo(10_000);
        assertThat(entries(session, "HOLD_RELEASE")).isEqualTo(1);
        assertThat(entries(session, "PAYMENT_CREDIT")).isZero();
        assertThat(payments.resolve(session, true)).isEqualTo(Resolution.UNCHANGED);
        assertThat(wallet.balance(fixture.owner())).isEqualTo(10_000); // released once
    }

    @Test
    void holdLimitWithoutEvidence_shouldReturnPointsAndOpenReviewWithoutAnOrder() {
        fund(10_000);
        long session = admit("Points_limit_key_01", 10_000);
        deadlines(session, -3000, -10);
        assertThat(payments.resolve(session, true)).isEqualTo(Resolution.PAYMENT_REVIEW);
        assertThat(wallet.balance(fixture.owner())).isEqualTo(10_000);
        assertThat(entries(session, "HOLD_RELEASE")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders", Long.class)).isZero();
    }

    @Test
    void lateCapture_shouldReturnHeldPointsAndCreditTheCapturedCashExactlyOnce() {
        fund(10_000);
        long session = admit("Points_late_key_001", 10_000);
        deadlines(session, -3000, 3000);
        sessions.insertEvidence(session, sessions.findById(session).orElseThrow().txnRef(), "IPN", "late-" + session, "00", null, "L1",
                (PAYABLE - 10_000) * 100, "CAPTURED", Instant.now().minusSeconds(60), null, null, "{}", Instant.now());

        assertThat(payments.resolve(session, false)).isEqualTo(Resolution.RECOVERY_CREDITED);
        assertThat(wallet.balance(fixture.owner())).isEqualTo(PAYABLE); // 10,000 held back plus 22,000 captured
        assertThat(entries(session, "PAYMENT_CREDIT")).isEqualTo(1);
        assertThat(entries(session, "HOLD_RELEASE")).isEqualTo(1);
        assertThat(payments.resolve(session, false)).isEqualTo(Resolution.UNCHANGED);
        assertThat(wallet.balance(fixture.owner())).isEqualTo(PAYABLE);
    }
}

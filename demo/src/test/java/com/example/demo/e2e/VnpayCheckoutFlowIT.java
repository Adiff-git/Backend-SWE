package com.example.demo.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.demo.checkout.dto.request.CheckoutRequest;
import com.example.demo.checkout.service.CheckoutService;
import com.example.demo.checkout.payment.repository.PaymentSessionRepository;
import com.example.demo.checkout.payment.service.CheckoutPaymentService;
import com.example.demo.checkout.payment.service.CheckoutPaymentService.Resolution;
import com.example.demo.config.CheckoutIntegrationSupport;
import com.example.demo.fixture.checkout.VnpayPaymentFixtures;
import com.example.demo.points.service.PointWalletService;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/** T017 / V07–V14 / V26: the payment flow end to end, including races between release and verification. */
@TestPropertySource(properties = {
        "checkout.vnpay.enabled=true", "checkout.vnpay.tmn-code=TESTCODE", "checkout.vnpay.hash-secret=test-secret",
        "checkout.vnpay.return-url=https://shop.example.test/payment/return",
        "checkout.vnpay.ipn-url=https://shop.example.test/api/payments/vnpay/ipn"})
class VnpayCheckoutFlowIT extends CheckoutIntegrationSupport {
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
    void confirmedOrder_shouldKeepTheQuotedPriceAndDistinctQuotePaymentAndPlacementTimes() {
        long session = admit("Flow_times_key_00001", 0);
        // The catalog price moves after the quote. The order must still be created at the quoted price.
        jdbc.update("UPDATE product_variants SET base_price = base_price * 2");
        deadlines(session, 600, 3000); // the quote is two hours old
        Instant quoted = jdbc.queryForObject("SELECT quoted_at FROM checkout_payment_sessions WHERE id=?", Timestamp.class, session).toInstant();
        Instant paid = Instant.now().minusSeconds(30).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        evidence(session, "CAPTURED", paid, "00", "F1");

        assertThat(payments.resolve(session, false)).isEqualTo(Resolution.ORDER_CREATED);
        var order = jdbc.queryForMap("SELECT payable_total::bigint AS total, placed_at FROM orders");
        assertThat(order.get("total")).isEqualTo(PAYABLE);
        Instant placed = ((Timestamp) order.get("placed_at")).toInstant();
        Instant paidAt = jdbc.queryForObject("SELECT paid_at FROM checkout_payment_sessions WHERE id=?", Timestamp.class, session).toInstant();
        assertThat(paidAt).isEqualTo(paid.truncatedTo(java.time.temporal.ChronoUnit.MICROS));
        assertThat(quoted).isBefore(paidAt);
        assertThat(placed).isAfter(paidAt); // placement happens when the order is created, after payment
        Instant pricedAt = jdbc.queryForObject("SELECT min(pricing_instant_snapshot) FROM order_items", Timestamp.class).toInstant();
        assertThat(pricedAt).isBeforeOrEqualTo(placed);
    }

    @Test
    void releaseAndVerificationRacing_shouldNeverBothCreateAnOrderAndCreditThePayment() throws Exception {
        long session = admit("Flow_race_key_000001", 0);
        deadlines(session, 600, 3000);
        evidence(session, "CAPTURED", Instant.now().minusSeconds(30), "00", "R1");
        CountDownLatch go = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        List<Callable<Resolution>> calls = List.of(() -> { go.await(); return payments.resolve(session, true); },
                () -> { go.await(); return payments.resolve(session, false); });
        var futures = calls.stream().map(pool::submit).toList();
        go.countDown();
        for (var future : futures) future.get();
        pool.shutdown();

        assertThat(state(session)).isEqualTo("ORDER_CREATED"); // an on-time capture is never turned into a credit
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders", Long.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM point_ledger WHERE payment_session_id=? AND entry_type='PAYMENT_CREDIT'", Long.class, session)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM checkout_holds WHERE state='ACTIVE'", Long.class)).isZero();
    }

    @Test
    void captureDiscoveredAfterTheDeadline_shouldBeCreditedOnceEvenWhenRevisited() {
        long session = admit("Flow_after_key_00001", 3_000);
        deadlines(session, -3000, 3000); // the deadline passed long ago, the hold limit has not
        evidence(session, "CAPTURED", Instant.now().minusSeconds(60), "00", "A1"); // paid after the deadline
        assertThat(payments.resolve(session, false)).isEqualTo(Resolution.RECOVERY_CREDITED);
        assertThat(payments.resolve(session, true)).isEqualTo(Resolution.UNCHANGED);
        assertThat(payments.resolve(session, false)).isEqualTo(Resolution.UNCHANGED);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM point_ledger WHERE payment_session_id=? AND entry_type='PAYMENT_CREDIT'", Long.class, session)).isEqualTo(1);
        assertThat(wallet.balance(fixture.owner())).isEqualTo(PAYABLE); // held points back plus the captured cash, once
    }
}

package com.example.demo.checkout.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.demo.checkout.dto.request.CheckoutRequest;
import com.example.demo.checkout.exception.CheckoutCartHeldException;
import com.example.demo.checkout.exception.CheckoutKeyConflictException;
import com.example.demo.checkout.exception.VnpayAmountOutOfRangeException;
import com.example.demo.config.CheckoutIntegrationSupport;
import com.example.demo.fixture.checkout.VnpayPaymentFixtures;
import com.example.demo.inventory.service.InventoryService;
import com.example.demo.points.exception.InsufficientPointsException;
import com.example.demo.points.service.PointWalletService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/** T022 / T023: VNPAY admission, holds, amount range, points hold and shared cart-line ownership. */
@TestPropertySource(properties = {
        "checkout.vnpay.enabled=true", "checkout.vnpay.tmn-code=TESTCODE", "checkout.vnpay.hash-secret=test-secret",
        "checkout.vnpay.return-url=https://shop.example.test/payment/return",
        "checkout.vnpay.ipn-url=https://shop.example.test/api/payments/vnpay/ipn"})
class VnpayAdmissionIT extends CheckoutIntegrationSupport {
    private static final long PAYABLE = 32_000; // 2 x 1,000 plus 30,000 shipping in the shared fixture
    @Autowired CheckoutService checkout;
    @Autowired PointWalletService wallet;
    @Autowired InventoryService inventory;
    @Autowired com.example.demo.voucher.service.VoucherService vouchers;
    private long vnpay;

    @BeforeEach void enableMethod() {
        jdbc.update("UPDATE payment_methods SET active=TRUE WHERE code='VNPAY'");
        vnpay = jdbc.queryForObject("SELECT id FROM payment_methods WHERE code='VNPAY'", Long.class);
    }

    @AfterEach void clean() {
        jdbc.update("UPDATE payment_methods SET active=FALSE WHERE code='VNPAY'");
        jdbc.execute("TRUNCATE users CASCADE");
    }

    private CheckoutRequest online(long points) {
        return new CheckoutRequest(fixture.address(), vnpay, null, points == 0 ? null : BigDecimal.valueOf(points));
    }

    private void fund(long amount) { wallet.creditPayment(fixture.owner(), amount, VnpayPaymentFixtures.session(jdbc, fixture.owner())); }

    @Test
    void admission_shouldCommitQuoteHoldsPointsAndSignedUrlWithoutAnOrder() {
        fund(10_000);
        long before = available();
        var session = checkout.place(fixture.owner(), "Vnpay_admit_key_0001", online(2_000)).session();

        assertThat(session.status()).isEqualTo("AWAITING_PAYMENT");
        assertThat(session.totalVnd()).isEqualTo(PAYABLE);
        assertThat(session.pointsUsedVnd()).isEqualTo(2_000);
        assertThat(session.amountVnd()).isEqualTo(PAYABLE - 2_000);
        assertThat(session.expiresAt()).isEqualTo(session.quotedAt().truncatedTo(java.time.temporal.ChronoUnit.SECONDS).plusSeconds(900));
        assertThat(session.paymentUrl()).contains("vnp_Amount=" + (PAYABLE - 2_000) * 100, "vnp_SecureHash=", "vnp_TmnCode=TESTCODE");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cart_items WHERE id=?", Long.class, fixture.item())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM checkout_holds WHERE state='ACTIVE' AND session_id=?", Long.class,
                session.paymentId())).isPositive();
        assertThat(wallet.balance(fixture.owner())).isEqualTo(8_000);
        assertThat(jdbc.queryForMap("SELECT entry_type,amount,payment_session_id FROM point_ledger WHERE entry_type='ORDER_SPEND'"))
                .containsEntry("amount", -2_000L).containsEntry("payment_session_id", session.paymentId());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM checkout_payment_jobs WHERE job_type='EXPIRY_CHECK' AND state='SCHEDULED' "
                + "AND run_at=?", Long.class, java.sql.Timestamp.from(session.expiresAt()))).isEqualTo(1);
        assertThat(available()).isLessThan(before); // held units count like committed reservations

        var replay = checkout.place(fixture.owner(), "Vnpay_admit_key_0001", online(2_000)).session();
        assertThat(replay).isEqualTo(session);
        assertThat(wallet.balance(fixture.owner())).isEqualTo(8_000);
        assertThatThrownBy(() -> checkout.place(fixture.owner(), "Vnpay_admit_key_0001", online(1_000)))
                .isInstanceOf(CheckoutKeyConflictException.class);
    }

    @Test
    void cashOutsideTheProviderRange_shouldBeRejectedBeforeAnyClaimSessionOrHold() {
        fund(40_000);
        assertThatThrownBy(() -> checkout.place(fixture.owner(), "Vnpay_range_key_0001", online(27_001)))
                .isInstanceOf(VnpayAmountOutOfRangeException.class); // 4,999 cash
        assertThatThrownBy(() -> checkout.place(fixture.owner(), "Vnpay_range_key_0002", online(PAYABLE)))
                .isInstanceOf(VnpayAmountOutOfRangeException.class); // fully covered, no cash
        assertThat(jdbc.queryForObject("SELECT count(*) FROM checkout_requests WHERE idempotency_key LIKE 'Vnpay_range%'", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM checkout_payment_sessions WHERE terminal_code='TESTCODE'", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM checkout_holds", Long.class)).isZero();
        assertThat(wallet.balance(fixture.owner())).isEqualTo(40_000);
        // The inclusive lower bound is accepted.
        assertThat(checkout.place(fixture.owner(), "Vnpay_range_key_0003", online(27_000)).session().amountVnd()).isEqualTo(5_000);
    }

    @Test
    void insufficientPoints_shouldRollBackTheWholeAdmission() {
        fund(1_000);
        assertThatThrownBy(() -> checkout.place(fixture.owner(), "Vnpay_points_key_001", online(2_000)))
                .isInstanceOf(InsufficientPointsException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM checkout_requests WHERE idempotency_key LIKE 'Vnpay_points%'", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM checkout_payment_sessions WHERE terminal_code='TESTCODE'", Long.class)).isZero();
        assertThat(wallet.balance(fixture.owner())).isEqualTo(1_000);
    }

    @Test
    void lineHeldByAnotherSession_shouldRejectBothCodAndVnpayCheckoutsWithoutSideEffects() {
        checkout.place(fixture.owner(), "Vnpay_held_key_00001", online(0));
        long orders = jdbc.queryForObject("SELECT count(*) FROM orders", Long.class);

        assertThatThrownBy(() -> checkout.place(fixture.owner(), "Cod_other_key_000001", new CheckoutRequest(fixture.address(), 1L, null)))
                .isInstanceOf(CheckoutCartHeldException.class);
        assertThatThrownBy(() -> checkout.place(fixture.owner(), "Vnpay_held_key_00002", online(0)))
                .isInstanceOf(CheckoutCartHeldException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders", Long.class)).isEqualTo(orders);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM checkout_requests WHERE idempotency_key LIKE '%_key_0%'", Long.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM checkout_payment_sessions WHERE terminal_code='TESTCODE'", Long.class)).isEqualTo(1);
    }

    @Test
    void inactiveOrDisabledVnpay_shouldBeAnInvalidMethod() {
        jdbc.update("UPDATE payment_methods SET active=FALSE WHERE code='VNPAY'");
        assertThatThrownBy(() -> checkout.place(fixture.owner(), "Vnpay_off_key_000001", online(0)))
                .isInstanceOf(com.example.demo.checkout.exception.InvalidCheckoutRequestException.class);
    }

    @Test
    void voucherHeldByAPaymentSession_shouldBlockItsEntitlementAndCountAgainstCapacity() {
        long[] ids = transactions.execute(tx -> {
            long definition = com.example.demo.fixture.voucher.VoucherFixtures.definition(jdbc, "HOLD_" + System.nanoTime(), "FIXED_AMOUNT",
                    BigDecimal.TEN, 1L, 3L);
            long usage = com.example.demo.fixture.voucher.VoucherFixtures.usage(jdbc, definition, fixture.owner());
            long foreignUsage = com.example.demo.fixture.voucher.VoucherFixtures.usage(jdbc, definition, fixture.foreign());
            Instant granted = Instant.now().minusSeconds(5);
            return new long[] {definition,
                    com.example.demo.fixture.voucher.VoucherFixtures.grant(jdbc, definition, fixture.owner(), usage, granted),
                    com.example.demo.fixture.voucher.VoucherFixtures.grant(jdbc, definition, fixture.foreign(), foreignUsage, granted)};
        });
        jdbc.update("UPDATE carts SET voucher_entitlement_id=? WHERE id=?", ids[1], fixture.cart());

        var session = checkout.place(fixture.owner(), "Vnpay_voucher_key_001", online(0)).session();
        assertThat(session.amountVnd()).isEqualTo(PAYABLE - 10);
        assertThat(jdbc.queryForObject("SELECT voucher_entitlement_id FROM checkout_holds WHERE session_id=? AND voucher_entitlement_id IS NOT NULL",
                Long.class, session.paymentId())).isEqualTo(ids[1]);
        assertThat(jdbc.queryForObject("SELECT state FROM voucher_entitlements WHERE id=?", String.class, ids[1])).isEqualTo("AVAILABLE");

        // The single-use entitlement is held, and the held redemption uses the definition's only global slot.
        assertThatThrownBy(() -> transactions.execute(tx -> vouchers.lockCheckoutVoucher(fixture.owner(), ids[1],
                java.math.BigInteger.valueOf(2_000), java.util.Map.of(), Instant.now())))
                .isInstanceOfSatisfying(com.example.demo.voucher.exception.CheckoutVoucherNotApplicableException.class,
                        e -> assertThat(e.getProperties()).containsEntry("reason", "ENTITLEMENT_UNAVAILABLE"));
        assertThatThrownBy(() -> transactions.execute(tx -> vouchers.lockCheckoutVoucher(fixture.foreign(), ids[2],
                java.math.BigInteger.valueOf(2_000), java.util.Map.of(), Instant.now())))
                .isInstanceOfSatisfying(com.example.demo.voucher.exception.CheckoutVoucherNotApplicableException.class,
                        e -> assertThat(e.getProperties()).containsEntry("reason", "GLOBAL_USAGE_EXHAUSTED"));
    }

    private long available() {
        UUID variant = jdbc.queryForObject("SELECT product_variant_id FROM cart_items WHERE id=?", UUID.class, fixture.item());
        return transactions.execute(s -> inventory.lockAvailability(List.of(variant)).get(variant).getAvailableQuantity());
    }
}

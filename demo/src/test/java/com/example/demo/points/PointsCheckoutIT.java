package com.example.demo.points;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.demo.checkout.dto.request.CheckoutRequest;
import com.example.demo.checkout.exception.CheckoutKeyConflictException;
import com.example.demo.checkout.service.CheckoutService;
import com.example.demo.config.CheckoutIntegrationSupport;
import com.example.demo.order.dto.request.CancelOrderRequest;
import com.example.demo.order.service.OrderService;
import com.example.demo.points.exception.InsufficientPointsException;
import com.example.demo.points.exception.PointsInvalidException;
import com.example.demo.fixture.checkout.VnpayPaymentFixtures;
import com.example.demo.points.service.PointWalletService;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** V21 for COD: spending, replay, invalid and insufficient values, return on cancellation. */
class PointsCheckoutIT extends CheckoutIntegrationSupport {
    private static final long PAYABLE = 32_000; // 2 x 1,000 plus 30,000 shipping in the shared fixture
    private static final AtomicLong SESSIONS = new AtomicLong(70_000);
    @Autowired CheckoutService checkout;
    @Autowired OrderService orders;
    @Autowired PointWalletService wallet;

    @AfterEach void cleanPoints() { jdbc.execute("TRUNCATE users CASCADE"); }

    private void fund(long amount) { wallet.creditPayment(fixture.owner(), amount, VnpayPaymentFixtures.session(jdbc, fixture.owner())); }

    private CheckoutRequest request(Object points) {
        return new CheckoutRequest(fixture.address(), 1L, null, points == null ? null : new BigDecimal(points.toString()));
    }

    @Test
    void partPaymentSpendsPointsOnceAndRecordsTheSplit() {
        fund(10_000);
        var receipt = checkout.checkout(fixture.owner(), "Points_part_payment_1", request(3_000));
        long order = receipt.getOrder().getId();

        var header = (com.example.demo.checkout.dto.response.CheckoutOrderReceiptV5) receipt.getOrder();
        assertThat(header.getPointsUsedVnd().getAmount()).isEqualTo(BigInteger.valueOf(3_000));
        assertThat(header.getCashPayableVnd().getAmount()).isEqualTo(BigInteger.valueOf(PAYABLE - 3_000));
        assertThat(jdbc.queryForMap("SELECT points_used_vnd,cash_payable_vnd::bigint AS cash_payable_vnd FROM orders WHERE id=?", order))
                .containsEntry("points_used_vnd", 3_000L).containsEntry("cash_payable_vnd", PAYABLE - 3_000);
        assertThat(jdbc.queryForObject("SELECT receipt_version FROM checkout_receipts WHERE order_id=?", Integer.class, order)).isEqualTo(5);
        assertThat(wallet.balance(fixture.owner())).isEqualTo(7_000);
        assertThat(jdbc.queryForMap("SELECT entry_type,amount,balance_after,order_id FROM point_ledger WHERE entry_type='ORDER_SPEND'"))
                .containsEntry("amount", -3_000L).containsEntry("balance_after", 7_000L).containsEntry("order_id", order);

        var replay = checkout.checkout(fixture.owner(), "Points_part_payment_1", request(3_000));
        assertThat(replay.getOrder().getId()).isEqualTo(order);
        assertThat(wallet.balance(fixture.owner())).isEqualTo(7_000);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM point_ledger WHERE entry_type='ORDER_SPEND'", Long.class)).isEqualTo(1);
        // Same value written differently is the same request. A different value or none is not.
        assertThat(checkout.checkout(fixture.owner(), "Points_part_payment_1", request("3000.0")).getOrder().getId()).isEqualTo(order);
        assertThatThrownBy(() -> checkout.checkout(fixture.owner(), "Points_part_payment_1", request(2_000)))
                .isInstanceOf(CheckoutKeyConflictException.class);
        assertThatThrownBy(() -> checkout.checkout(fixture.owner(), "Points_part_payment_1", request(null)))
                .isInstanceOf(CheckoutKeyConflictException.class);

        var detail = orders.getOrder(fixture.owner(), order);
        assertThat(detail.getPointsUsedVnd()).isEqualTo(3_000);
        assertThat(detail.getCashPayableVnd()).isEqualTo(PAYABLE - 3_000);
    }

    @Test
    void noPointsKeepsTheEarlierReceiptVersionAndFingerprint() {
        fund(5_000);
        var receipt = checkout.checkout(fixture.owner(), "Points_zero_explicit_1", request(0));
        assertThat(jdbc.queryForObject("SELECT receipt_version FROM checkout_receipts WHERE order_id=?", Integer.class,
                receipt.getOrder().getId())).isEqualTo(4);
        // An omitted value and an explicit zero are the same request.
        assertThat(checkout.checkout(fixture.owner(), "Points_zero_explicit_1", request(null)).getOrder().getId())
                .isEqualTo(receipt.getOrder().getId());
        assertThat(wallet.balance(fixture.owner())).isEqualTo(5_000);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM point_ledger WHERE entry_type='ORDER_SPEND'", Long.class)).isZero();
        assertThat(orders.getOrder(fixture.owner(), receipt.getOrder().getId()).getCashPayableVnd()).isEqualTo(PAYABLE);
    }

    @Test
    void pointsMayCoverTheWholeTotalWithCod() {
        fund(40_000);
        var receipt = checkout.checkout(fixture.owner(), "Points_full_cover_key_1", request(PAYABLE));
        assertThat(jdbc.queryForMap("SELECT points_used_vnd,cash_payable_vnd::bigint AS cash_payable_vnd FROM orders WHERE id=?", receipt.getOrder().getId()))
                .containsEntry("points_used_vnd", PAYABLE).containsEntry("cash_payable_vnd", 0L);
        assertThat(wallet.balance(fixture.owner())).isEqualTo(40_000 - PAYABLE);
    }

    @Test
    void invalidAndInsufficientPointsRejectTheWholeCheckoutAndLeaveTheKeyReusable() {
        fund(1_000);
        for (Object invalid : new Object[] {-1, "1.5", PAYABLE + 1})
            assertThatThrownBy(() -> checkout.checkout(fixture.owner(), "Points_invalid_key_01", request(invalid)))
                    .as(String.valueOf(invalid)).isInstanceOf(PointsInvalidException.class);
        assertThatThrownBy(() -> checkout.checkout(fixture.owner(), "Points_invalid_key_01", request(2_000)))
                .isInstanceOf(InsufficientPointsException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders WHERE customer_id=?", Long.class, fixture.owner())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM checkout_receipts WHERE customer_id=?", Long.class, fixture.owner())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cart_items WHERE id=?", Long.class, fixture.item())).isEqualTo(1);
        assertThat(wallet.balance(fixture.owner())).isEqualTo(1_000);

        fund(5_000);
        assertThat(checkout.checkout(fixture.owner(), "Points_invalid_key_01", request(2_000)).getOrder().getId()).isPositive();
        assertThat(wallet.balance(fixture.owner())).isEqualTo(4_000);
    }

    @Test
    void cancellingACodOrderReturnsThePointsOnce() {
        fund(10_000);
        long order = checkout.checkout(fixture.owner(), "Points_cancel_return_01", request(4_000)).getOrder().getId();
        assertThat(wallet.balance(fixture.owner())).isEqualTo(6_000);

        orders.cancelOrder(fixture.owner(), order, new CancelOrderRequest("Changed my mind"));
        assertThat(wallet.balance(fixture.owner())).isEqualTo(10_000);
        assertThat(jdbc.queryForMap("SELECT amount,order_id FROM point_ledger WHERE entry_type='ORDER_REFUND'"))
                .containsEntry("amount", 4_000L).containsEntry("order_id", order);

        orders.cancelOrder(fixture.owner(), order, new CancelOrderRequest("Changed my mind"));
        assertThat(wallet.balance(fixture.owner())).isEqualTo(10_000);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM point_ledger WHERE entry_type='ORDER_REFUND'", Long.class)).isEqualTo(1);
        long ledger = jdbc.queryForObject("SELECT sum(amount) FROM point_ledger", Long.class);
        assertThat(ledger).isEqualTo(10_000);
    }
}

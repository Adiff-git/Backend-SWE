package com.example.demo.order.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.demo.checkout.dto.request.CheckoutRequest;
import com.example.demo.checkout.service.CheckoutService;
import com.example.demo.config.CheckoutIntegrationSupport;
import com.example.demo.fixture.checkout.VnpayPaymentFixtures;
import com.example.demo.fixture.inventory.InventoryFixtures;
import com.example.demo.order.dto.request.AdminOrderStatusRequest;
import com.example.demo.order.dto.request.CancelOrderRequest;
import com.example.demo.order.dto.request.OrderListRequest;
import com.example.demo.order.entity.OrderStatus;
import com.example.demo.order.service.impl.AdminOrderService;
import com.example.demo.points.service.PointWalletService;
import java.math.BigDecimal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** The order payment record: COD is collected on completion by an admin; points-only and cancelled orders settle on their own. */
class OrderPaymentIT extends CheckoutIntegrationSupport {
    private static final long PAYABLE = 32_000; // 2 x 1,000 plus 30,000 shipping in the shared fixture
    @Autowired CheckoutService checkout;
    @Autowired AdminOrderService admin;
    @Autowired OrderService orders;
    @Autowired PointWalletService wallet;

    @AfterEach void clean() { jdbc.execute("TRUNCATE users CASCADE"); }

    private long place(String key, Object points) {
        InventoryFixtures.supplyStock(jdbc, fixture.variant(), 10);
        return checkout.checkout(fixture.owner(), key,
                new CheckoutRequest(fixture.address(), 1L, null, points == null ? null : new BigDecimal(points.toString()))).getOrder().getId();
    }

    private void fund(long amount) { wallet.creditPayment(fixture.owner(), amount, VnpayPaymentFixtures.session(jdbc, fixture.owner())); }

    @Test void codOrder_shouldBeUnpaidUntilAnAdminCompletesIt() {
        long id = place("Payment_cod_complete_1", null);
        var placed = orders.getOrder(fixture.owner(), id).getPayment();
        assertThat(placed.method()).isEqualTo("COD");
        assertThat(placed.status()).isEqualTo("UNPAID");
        assertThat(placed.amountVnd()).isEqualTo(PAYABLE);
        assertThat(placed.paidAt()).isNull();
        assertThat(orders.listOrders(fixture.owner(), new OrderListRequest(0, 20, null, "placedAt,desc")).getItems().getFirst().getPaymentStatus())
                .isEqualTo("UNPAID");

        jdbc.update("UPDATE orders SET status='SHIPPING' WHERE id=?", id);
        assertThat(orders.getOrder(fixture.owner(), id).getPayment().status()).isEqualTo("UNPAID");
        admin.process(fixture.foreign(), id, new AdminOrderStatusRequest(OrderStatus.COMPLETED, new CancelOrderRequest(null)));

        var buyer = orders.getOrder(fixture.owner(), id);
        assertThat(buyer.getPayment().status()).isEqualTo("PAID");
        assertThat(buyer.getPayment().paidAt()).isEqualTo(buyer.getCompletedAt());
        assertThat(buyer.getPayment().confirmedBy()).isNull(); // the buyer never sees the admin
        assertThat(admin.detail(id).order().getPayment().confirmedBy()).isEqualTo(fixture.foreign());
        assertThat(orders.listOrders(fixture.owner(), new OrderListRequest(0, 20, null, "placedAt,desc")).getItems().getFirst().getPaymentStatus())
                .isEqualTo("PAID");
    }

    @Test void codOrderPaidPartlyWithPoints_shouldVoidTheCashAndReturnThePointsOnCancel() {
        fund(10_000);
        long id = place("Payment_cod_part_points", 3_000);
        var payment = orders.getOrder(fixture.owner(), id).getPayment();
        assertThat(payment.status()).isEqualTo("UNPAID");
        assertThat(payment.amountVnd()).isEqualTo(PAYABLE - 3_000);
        assertThat(payment.pointsUsedVnd()).isEqualTo(3_000);
        assertThat(wallet.balance(fixture.owner())).isEqualTo(7_000);

        orders.cancelOrder(fixture.owner(), id, new CancelOrderRequest("changed my mind"));
        assertThat(orders.getOrder(fixture.owner(), id).getPayment().status()).isEqualTo("VOID");
        assertThat(wallet.balance(fixture.owner())).isEqualTo(10_000);
    }

    @Test void codOrderPaidEntirelyWithPoints_shouldBePaidAtPlacementAndRefundedOnCancel() {
        fund(PAYABLE);
        long id = place("Payment_cod_all_points", PAYABLE);
        var payment = orders.getOrder(fixture.owner(), id).getPayment();
        assertThat(payment.status()).isEqualTo("PAID");
        assertThat(payment.amountVnd()).isZero();
        assertThat(payment.pointsUsedVnd()).isEqualTo(PAYABLE);
        assertThat(payment.paidAt()).isNotNull();
        assertThat(wallet.balance(fixture.owner())).isZero();

        orders.cancelOrder(fixture.owner(), id, new CancelOrderRequest("changed my mind"));
        var refunded = orders.getOrder(fixture.owner(), id).getPayment();
        assertThat(refunded.status()).isEqualTo("REFUNDED");
        assertThat(refunded.refundedAt()).isNotNull();
        assertThat(wallet.balance(fixture.owner())).isEqualTo(PAYABLE);
    }

    @Test void paymentRecord_shouldRejectIllegalTransitionsAndChangesToAmounts() {
        long id = place("Payment_guard_key_01", null);
        assertThatThrownBy(() -> jdbc.update("UPDATE order_payments SET status='REFUNDED', paid_at=NOW(), refunded_at=NOW() WHERE order_id=?", id))
                .hasStackTraceContaining("immutable");
        assertThatThrownBy(() -> jdbc.update("UPDATE order_payments SET amount_vnd=1 WHERE order_id=?", id)).hasStackTraceContaining("immutable");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM order_payments WHERE order_id=?", id)).hasStackTraceContaining("immutable");
        orders.cancelOrder(fixture.owner(), id, new CancelOrderRequest("changed my mind"));
        assertThatThrownBy(() -> jdbc.update("UPDATE order_payments SET status='UNPAID' WHERE order_id=?", id)).hasStackTraceContaining("immutable");
    }
}

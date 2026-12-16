package com.example.demo.order.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.demo.catalog.dto.response.SellingPrice;
import com.example.demo.order.dto.response.AdminOrderResponse;
import com.example.demo.order.dto.response.OrderDetailResponse;
import com.example.demo.order.dto.response.OrderPaymentResponse;
import com.example.demo.order.dto.response.OrderTimelineEvent;
import com.example.demo.order.entity.OrderStatus;
import java.math.BigInteger;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class OrderTimelineAssemblerTest {

    private static OrderDetailResponse baseOrder(
            OrderStatus status, Instant placedAt, Instant cancelledAt, Instant completedAt, String methodCode) {
        SellingPrice price = new SellingPrice(BigInteger.valueOf(100_000), "VND");
        OrderDetailResponse detail = new OrderDetailResponse(
                1024L, "ORD-1024", placedAt, status, "Alice", "0901234567", "123 St",
                List.of(), price, price, cancelledAt, completedAt, null,
                new SellingPrice(BigInteger.ZERO, "VND"), null,
                new SellingPrice(BigInteger.valueOf(30_000), "VND"), 1L, null, 0L, 100_000L);
        if (methodCode != null) {
            detail = detail.withPayment(new OrderPaymentResponse(
                    methodCode, "PAID", 100_000L, 0L, placedAt, null, null, null));
        }
        return detail;
    }

    @Test
    void codPendingOrderEmitsSinglePendingEvent() {
        Instant placed = Instant.parse("2026-12-12T07:00:00Z");
        OrderDetailResponse detail = baseOrder(OrderStatus.PENDING, placed, null, null, "COD");

        List<OrderTimelineEvent> timeline = OrderTimelineAssembler.assemble(detail, List.of());

        assertThat(timeline).containsExactly(new OrderTimelineEvent(OrderStatus.PENDING, placed));
    }

    @Test
    void vnpayConfirmedOrderEmitsConfirmedAsInitialEvent() {
        Instant placed = Instant.parse("2026-12-12T07:00:00Z");
        OrderDetailResponse detail = baseOrder(OrderStatus.CONFIRMED, placed, null, null, "VNPAY");

        List<OrderTimelineEvent> timeline = OrderTimelineAssembler.assemble(detail, List.of());

        assertThat(timeline).containsExactly(new OrderTimelineEvent(OrderStatus.CONFIRMED, placed));
    }

    @Test
    void customerCancelledCodOrderIncludesPlacedAndCancelled() {
        Instant placed = Instant.parse("2026-12-12T07:00:00Z");
        Instant cancelled = Instant.parse("2026-12-12T08:30:00Z");
        OrderDetailResponse detail = baseOrder(OrderStatus.CANCELLED, placed, cancelled, null, "COD");

        List<OrderTimelineEvent> timeline = OrderTimelineAssembler.assemble(detail, List.of());

        assertThat(timeline).containsExactly(
                new OrderTimelineEvent(OrderStatus.PENDING, placed),
                new OrderTimelineEvent(OrderStatus.CANCELLED, cancelled));
    }

    @Test
    void adminCompletedOrderDeduplicatesCompletedEvent() {
        Instant placed = Instant.parse("2026-12-12T07:00:00Z");
        Instant completed = Instant.parse("2026-12-14T02:30:00Z");
        OrderDetailResponse detail = baseOrder(OrderStatus.COMPLETED, placed, null, completed, "COD");
        var transition = new AdminOrderResponse.Transition(99L, OrderStatus.SHIPPING, OrderStatus.COMPLETED, completed);

        List<OrderTimelineEvent> timeline = OrderTimelineAssembler.assemble(detail, List.of(transition));

        assertThat(timeline).containsExactly(
                new OrderTimelineEvent(OrderStatus.PENDING, placed),
                new OrderTimelineEvent(OrderStatus.COMPLETED, completed));
    }

    @Test
    void sameTimestampOrdersInitialBeforeTerminalCausally() {
        Instant now = Instant.parse("2026-12-12T07:00:00Z");
        OrderDetailResponse detail = baseOrder(OrderStatus.CANCELLED, now, now, null, "COD");

        List<OrderTimelineEvent> timeline = OrderTimelineAssembler.assemble(detail, List.of());

        assertThat(timeline).containsExactly(
                new OrderTimelineEvent(OrderStatus.PENDING, now),
                new OrderTimelineEvent(OrderStatus.CANCELLED, now));
    }
}

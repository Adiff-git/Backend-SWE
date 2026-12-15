package com.example.demo.order.service.impl;

import com.example.demo.order.dto.response.AdminOrderResponse;
import com.example.demo.order.dto.response.OrderDetailResponse;
import com.example.demo.order.dto.response.OrderTimelineEvent;
import com.example.demo.order.entity.OrderStatus;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Assembles a chronological, server-confirmed customer order timeline from existing persisted
 * order timestamps, payment metadata, and recorded admin transitions without exposing admin actors.
 */
public final class OrderTimelineAssembler {
    private static final Map<OrderStatus, Integer> CAUSAL_ORDER = new EnumMap<>(OrderStatus.class);

    static {
        CAUSAL_ORDER.put(OrderStatus.PENDING, 0);
        CAUSAL_ORDER.put(OrderStatus.CONFIRMED, 1);
        CAUSAL_ORDER.put(OrderStatus.SHIPPING, 2);
        CAUSAL_ORDER.put(OrderStatus.COMPLETED, 3);
        CAUSAL_ORDER.put(OrderStatus.CANCELLED, 4);
        CAUSAL_ORDER.put(OrderStatus.FAILED, 5);
    }

    private OrderTimelineAssembler() {
    }

    public static List<OrderTimelineEvent> assemble(
            OrderDetailResponse detail,
            List<AdminOrderResponse.Transition> transitions) {
        List<OrderTimelineEvent> events = new ArrayList<>();
        Instant placedAt = detail.getPlacedAt();
        if (placedAt != null) {
            OrderStatus initialStatus = initialStatusOf(detail);
            events.add(new OrderTimelineEvent(initialStatus, placedAt));
        }

        boolean hasCancelledTransition = false;
        boolean hasCompletedTransition = false;
        if (transitions != null) {
            for (AdminOrderResponse.Transition transition : transitions) {
                if (transition == null || transition.newStatus() == null || transition.transitionedAt() == null) {
                    continue;
                }
                if (transition.newStatus() == OrderStatus.CANCELLED) {
                    hasCancelledTransition = true;
                } else if (transition.newStatus() == OrderStatus.COMPLETED) {
                    hasCompletedTransition = true;
                }
                addIfAbsent(events, transition.newStatus(), transition.transitionedAt());
            }
        }

        if (detail.getStatus() == OrderStatus.CANCELLED && detail.getCancelledAt() != null && !hasCancelledTransition) {
            addIfAbsent(events, OrderStatus.CANCELLED, detail.getCancelledAt());
        }
        if (detail.getStatus() == OrderStatus.COMPLETED && detail.getCompletedAt() != null && !hasCompletedTransition) {
            addIfAbsent(events, OrderStatus.COMPLETED, detail.getCompletedAt());
        }

        events.sort(Comparator
                .comparing(OrderTimelineEvent::occurredAt)
                .thenComparingInt(e -> CAUSAL_ORDER.getOrDefault(e.status(), Integer.MAX_VALUE)));
        return List.copyOf(events);
    }

    private static OrderStatus initialStatusOf(OrderDetailResponse detail) {
        if (detail.getPayment() != null && "VNPAY".equalsIgnoreCase(detail.getPayment().method())) {
            return OrderStatus.CONFIRMED;
        }
        return OrderStatus.PENDING;
    }

    private static void addIfAbsent(List<OrderTimelineEvent> events, OrderStatus status, Instant occurredAt) {
        for (OrderTimelineEvent existing : events) {
            if (existing.status() == status && existing.occurredAt().equals(occurredAt)) {
                return;
            }
        }
        events.add(new OrderTimelineEvent(status, occurredAt));
    }
}

package com.example.demo.order.dto.response;

import com.example.demo.order.entity.OrderStatus;
import java.time.Instant;

/** A single server-confirmed status event in an order's lifecycle timeline. */
public record OrderTimelineEvent(OrderStatus status, Instant occurredAt) {
}

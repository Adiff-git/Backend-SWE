package com.example.demo.order.dto.request;

import com.example.demo.order.entity.OrderStatus;
import com.example.demo.order.exception.InvalidOrderRequestException;

public record AdminOrderStatusRequest(OrderStatus status, CancelOrderRequest cancellation) {
    public AdminOrderStatusRequest {
        boolean supported = status == OrderStatus.CONFIRMED
                || status == OrderStatus.SHIPPING
                || status == OrderStatus.COMPLETED
                || status == OrderStatus.CANCELLED;
        if (!supported
                || cancellation == null || !cancellation.isReasonValid()
                || status != OrderStatus.CANCELLED && cancellation.getReason() != null
                || cancellation.getReason() != null && cancellation.getReason().indexOf(0) >= 0) {
            throw new InvalidOrderRequestException();
        }
    }
}

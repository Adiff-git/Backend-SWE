package com.example.demo.order.dto.request;

import com.example.demo.order.entity.OrderStatus;
import com.example.demo.order.exception.InvalidOrderRequestException;

public record AdminOrderStatusRequest(OrderStatus status, CancelOrderRequest cancellation) {
    public AdminOrderStatusRequest {
        if (status != OrderStatus.CANCELLED && status != OrderStatus.COMPLETED
                || cancellation == null || !cancellation.isReasonValid()
                || status == OrderStatus.COMPLETED && cancellation.getReason() != null
                || cancellation.getReason() != null && cancellation.getReason().indexOf(0) >= 0) {
            throw new InvalidOrderRequestException();
        }
    }
}

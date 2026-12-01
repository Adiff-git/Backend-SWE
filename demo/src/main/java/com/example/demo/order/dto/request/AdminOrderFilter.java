package com.example.demo.order.dto.request;

import com.example.demo.order.entity.OrderStatus;
import com.example.demo.order.exception.InvalidOrderRequestException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

public record AdminOrderFilter(int page, int size, OrderStatus status, String orderNumber,
        Instant from, Instant to, String sort) {

    public AdminOrderFilter {
        if (page < 0 || size < 1 || size > 100 || (long) page * size > Integer.MAX_VALUE
                || !("newest".equals(sort) || "oldest".equals(sort))
                || orderNumber != null && (orderNumber.isBlank() || orderNumber.length() > 128 || orderNumber.indexOf(0) >= 0)
                || invalidDate(from) || invalidDate(to)
                || from != null && to != null && !from.isBefore(to)) {
            throw new InvalidOrderRequestException();
        }
    }

    private static boolean invalidDate(Instant date) {
        return date != null && (!date.equals(date.truncatedTo(ChronoUnit.MICROS))
                || date.isBefore(Instant.parse("0001-01-01T00:00:00Z"))
                || !date.isBefore(Instant.parse("+10000-01-01T00:00:00Z")));
    }

    public int offset() {
        return page * size;
    }
}

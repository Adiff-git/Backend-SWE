package com.example.demo.order.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;

/**
 * The payment record of an order. {@code amountVnd} is the cash portion; {@code pointsUsedVnd} was paid with points.
 * {@code confirmedBy} (the admin who collected COD cash) is never shown to the buyer.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record OrderPaymentResponse(String method, String status, long amountVnd, long pointsUsedVnd, Instant paidAt,
        Instant refundedAt, Long paymentId, Long confirmedBy) {

    public OrderPaymentResponse withoutAdmin() {
        return new OrderPaymentResponse(method, status, amountVnd, pointsUsedVnd, paidAt, refundedAt, paymentId, null);
    }
}

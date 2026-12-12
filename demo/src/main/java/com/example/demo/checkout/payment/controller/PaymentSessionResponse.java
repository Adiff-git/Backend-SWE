package com.example.demo.checkout.payment.controller;

import com.example.demo.checkout.dto.response.CheckoutReceiptResponse;
import com.example.demo.checkout.payment.PaymentSessionView;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;

/** The buyer's view of a payment session. Provider identifiers and review notes are never included. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record PaymentSessionResponse(long paymentId, String status, long totalVnd, long pointsUsedVnd, long amountVnd,
        Instant quotedAt, Instant expiresAt, String paymentUrl, Instant paidAt, Instant creditedAt, Long creditedVnd,
        Long orderId, CheckoutReceiptResponse receipt) {

    public static PaymentSessionResponse of(PaymentSessionView v, CheckoutReceiptResponse receipt) {
        return new PaymentSessionResponse(v.paymentId(), v.status(), v.totalVnd(), v.pointsUsedVnd(), v.amountVnd(), v.quotedAt(),
                v.expiresAt(), v.paymentUrl(), v.paidAt(), v.creditedAt(), v.creditedAt() == null ? null : v.amountVnd(), v.orderId(), receipt);
    }

    /** Sessions still moving return 202, finished ones 200. */
    public boolean processing() { return status.equals("AWAITING_PAYMENT") || status.equals("RECONCILING") || status.equals("PAYMENT_REVIEW"); }
}

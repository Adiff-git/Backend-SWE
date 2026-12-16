package com.example.demo.checkout.payment;

import java.time.Instant;

/** What the buyer may see of a payment session. Provider identifiers and review notes stay internal. */
public record PaymentSessionView(long paymentId, String status, long totalVnd, long pointsUsedVnd, long amountVnd,
        Instant quotedAt, Instant expiresAt, String paymentUrl, Instant paidAt, Instant creditedAt, Long orderId) {}

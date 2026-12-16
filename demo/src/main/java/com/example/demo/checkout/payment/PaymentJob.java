package com.example.demo.checkout.payment;

import java.time.Instant;

/** A durable unit of payment reconciliation work. */
public record PaymentJob(long id, long sessionId, Type type, int attempts, Instant runAt) {
    public enum Type { EXPIRY_CHECK, RECONCILE, FINAL_CHECK, RELEASE_FOLLOW_UP, MANUAL_REVIEW_FOLLOW_UP }
}

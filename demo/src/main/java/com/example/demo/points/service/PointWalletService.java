package com.example.demo.points.service;

import com.example.demo.points.entity.PointLedgerEntry;
import java.util.List;

/**
 * The store-points wallet (1 point = 1 VND). Every call joins the caller's transaction, locks the user row
 * (always the last lock in the checkout, payment and order lock order), applies the change and appends one ledger
 * entry. Calls are idempotent per source: repeating a source returns the entry already recorded and changes nothing.
 * A balance never goes below zero.
 */
public interface PointWalletService {
    record LedgerPage(List<PointLedgerEntry> items, int page, int size, long totalElements) {}

    record WalletSnapshot(long balance, LedgerPage ledger) {}

    long balance(long userId);

    LedgerPage ledger(long userId, int page, int size);

    /** Read balance and a ledger page from the same repeatable-read snapshot so concurrent writes cannot skew them. */
    WalletSnapshot view(long userId, int page, int size);

    /** Spend points on an order that already exists (COD). Throws {@code INSUFFICIENT_POINTS}. */
    PointLedgerEntry spendForOrder(long userId, long amount, long orderId);

    /** Hold points for a checkout payment session that has no order yet (VNPAY). */
    PointLedgerEntry spendForSession(long userId, long amount, long paymentSessionId);

    /** Return held points when a payment session is released without an order. */
    PointLedgerEntry releaseHold(long userId, long amount, long paymentSessionId);

    /** Credit a captured payment that cannot become an order (late or recovered capture). */
    PointLedgerEntry creditPayment(long userId, long amount, long paymentSessionId);

    /** Credit an order cancellation. {@code adminId} is the approving admin, or null for an immediate COD cancel. */
    PointLedgerEntry refundOrder(long userId, long amount, long orderId, Long adminId);

    /**
     * Record that an admin handed cash to the customer at a store. The same admin and key with the same user, amount
     * and note returns the recorded entry. A different request with that key throws {@code IDEMPOTENCY_KEY_CONFLICT}.
     */
    PointLedgerEntry cashOut(long adminId, long userId, long amount, String note, String idempotencyKey);
}

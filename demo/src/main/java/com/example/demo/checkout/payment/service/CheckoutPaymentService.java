package com.example.demo.checkout.payment.service;

import com.example.demo.cart.dto.response.CheckoutCartSeed;
import com.example.demo.checkout.payment.PaymentQuote;
import com.example.demo.checkout.payment.PaymentSessionView;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface CheckoutPaymentService {
    /**
     * Admits a VNPAY checkout in the caller's transaction, which already holds the cart, inventory, voucher and user locks:
     * commits the quote, holds (stock, voucher, points), the signed hosted-payment URL and the scheduled expiry work.
     * Throws {@code VNPAY_AMOUNT_OUT_OF_RANGE} before creating anything when the cash payable is not 5,000 to 50,000,000 VND.
     */
    PaymentSessionView admit(Admission admission);

    /** The committed session for a claim, for an exact replay. */
    PaymentSessionView replay(long checkoutRequestId);

    /** The buyer's own session, or empty for a missing or foreign one. */
    Optional<PaymentSessionView> findOwned(long owner, long paymentId);

    /** The booked receipt of a session that created an order. */
    Optional<com.example.demo.checkout.dto.response.CheckoutReceiptResponse> receiptOf(long owner, long paymentId);

    /** What {@link #resolve} did. */
    enum Resolution { UNCHANGED, RECONCILING, ORDER_CREATED, RECOVERY_CREDITED, FAILED, EXPIRED, PAYMENT_REVIEW }

    /**
     * Applies the verified evidence in one locked transaction, in the cart, session, inventory, voucher, user order:
     * creates the confirmed order for an on-time capture with active holds, credits a late or released capture to points,
     * releases holds and held points for a proven non-capture, or at the hold limit releases and opens review. Rechecks all
     * accepted evidence under the lock, so stale or duplicate calls are harmless.
     */
    Resolution resolve(long sessionId, boolean holdLimitReached);

    record Admission(long owner, long checkoutRequestId, Instant quotedAt, long quoteTotalVnd, long pointsUsedVnd,
            long cashPayableVnd, List<CheckoutCartSeed.Row> lines, Long voucherEntitlementId, PaymentQuote quote) {}
}

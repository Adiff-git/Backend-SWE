package com.example.demo.checkout.dto.response;

import com.example.demo.checkout.payment.PaymentSessionView;

/** The result of a checkout: a COD receipt, or a VNPAY payment session awaiting payment. Exactly one is set. */
public record CheckoutOutcome(CheckoutReceiptResponse receipt, PaymentSessionView session) {
    public static CheckoutOutcome ofReceipt(CheckoutReceiptResponse receipt) { return new CheckoutOutcome(receipt, null); }
    public static CheckoutOutcome ofSession(PaymentSessionView session) { return new CheckoutOutcome(null, session); }
}

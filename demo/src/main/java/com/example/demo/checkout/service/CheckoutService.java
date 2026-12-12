package com.example.demo.checkout.service;

import com.example.demo.checkout.dto.request.CheckoutRequest;
import com.example.demo.checkout.dto.response.CheckoutOutcome;
import com.example.demo.checkout.dto.response.CheckoutReceiptResponse;

public interface CheckoutService {
    /** Places a COD order or admits a VNPAY payment session, or replays the committed result for the key. */
    CheckoutOutcome place(Long owner, String key, CheckoutRequest request);

    /** COD-only convenience: the receipt of {@link #place}. A VNPAY result has no receipt yet and is rejected. */
    default CheckoutReceiptResponse checkout(Long owner, String key, CheckoutRequest request) {
        CheckoutOutcome outcome = place(owner, key, request);
        if (outcome.receipt() == null) throw new IllegalStateException("Checkout produced a payment session, not a receipt");
        return outcome.receipt();
    }
}

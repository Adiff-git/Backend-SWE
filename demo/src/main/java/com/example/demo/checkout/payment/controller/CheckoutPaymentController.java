package com.example.demo.checkout.payment.controller;

import com.example.demo.checkout.payment.service.CheckoutPaymentService;
import com.example.demo.common.identity.CurrentUserIdProvider;
import com.example.demo.user.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class CheckoutPaymentController {
    private final CurrentUserIdProvider identity;
    private final CheckoutPaymentService payments;

    /** The buyer's own payment session. A missing or someone else's session is {@code 404}. */
    @GetMapping("/api/me/checkout/payments/{paymentId}")
    public ResponseEntity<PaymentSessionResponse> status(@PathVariable long paymentId) {
        long owner = identity.getCurrentUserId();
        var view = payments.findOwned(owner, paymentId).orElseThrow(ResourceNotFoundException::new);
        var body = PaymentSessionResponse.of(view, payments.receiptOf(owner, paymentId).orElse(null));
        return ResponseEntity.ok().header("Cache-Control", "private, no-store").body(body);
    }
}

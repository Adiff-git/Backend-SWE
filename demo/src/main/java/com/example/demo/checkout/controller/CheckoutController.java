package com.example.demo.checkout.controller;

import com.example.demo.checkout.dto.request.CheckoutRequest;
import com.example.demo.checkout.dto.response.CheckoutReceiptResponse;
import com.example.demo.checkout.payment.PaymentMethodCatalog;
import com.example.demo.checkout.payment.controller.PaymentSessionResponse;
import com.example.demo.checkout.service.CheckoutService;
import com.example.demo.common.identity.CurrentUserIdProvider;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class CheckoutController {
    private final CurrentUserIdProvider identity;
    private final CheckoutRequestReader reader;
    private final CheckoutService service;
    private final PaymentMethodCatalog paymentMethods;
    private final com.example.demo.checkout.payment.service.CheckoutPaymentService payments;

    @Operation(summary = "List available payment methods",
            description = "Returns enabled payment methods. VNPAY requires an available runtime integration.")
    @GetMapping("/api/me/payment-methods")
    public ResponseEntity<List<PaymentMethodCatalog.PaymentMethod>> paymentMethods() {
        return ResponseEntity.ok().header("Cache-Control", "private, no-store").body(paymentMethods.listActive());
    }

    @Operation(summary = "Place a COD order or start a VNPAY payment session",
            description = "Requires MANAGE_CHECKOUT. Checkout adds the configured shipping fee after any voucher discount. "
                    + "Note and points to use are optional. An exact retry returns the original COD receipt or the same VNPAY session.",
            parameters = @Parameter(name = "Idempotency-Key", in = ParameterIn.HEADER, required = true,
                    schema = @Schema(pattern = "^[A-Za-z0-9_-]{16,128}$", minLength = 16, maxLength = 128)),
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = {
                        @Content(mediaType = "application/json", schema = @Schema(implementation = CheckoutRequest.class)),
                        @Content(mediaType = "application/*+json", schema = @Schema(implementation = CheckoutRequest.class))
                    }))
    @ApiResponse(responseCode = "201", description = "Order created or original receipt replayed.",
            headers = @Header(name = "Location", schema = @Schema(type = "string", format = "uri-reference")),
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = CheckoutReceiptResponse.class)))
    @ApiResponse(responseCode = "202", description = "VNPAY payment session is processing.",
            headers = @Header(name = "Location", schema = @Schema(type = "string", format = "uri-reference")),
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = PaymentSessionResponse.class)))
    @ApiResponse(responseCode = "200", description = "Existing VNPAY payment session reached a terminal state.",
            headers = @Header(name = "Location", schema = @Schema(type = "string", format = "uri-reference")),
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = PaymentSessionResponse.class)))
    @ApiResponse(responseCode = "400", description = "Invalid input, idempotency key or payment method.")
    @ApiResponse(responseCode = "401", description = "Authentication required.")
    @ApiResponse(responseCode = "403", description = "MANAGE_CHECKOUT required.")
    @ApiResponse(responseCode = "404", description = "Delivery address unavailable.")
    @ApiResponse(responseCode = "409", description = "Idempotency, voucher or concurrent checkout conflict.")
    @ApiResponse(responseCode = "415", description = "Unsupported request media type.")
    @ApiResponse(responseCode = "422", description = "No eligible items or checkout amount limit exceeded.")
    @PostMapping("/api/me/cart/checkout")
    public ResponseEntity<?> checkout(HttpServletRequest request) throws HttpMediaTypeNotSupportedException {
        String key = reader.readKey(request);
        var outcome = service.place(identity.getCurrentUserId(),key,reader.readRequest(request));
        if (outcome.receipt() != null) {
            CheckoutReceiptResponse receipt = outcome.receipt();
            return ResponseEntity.created(URI.create("/api/me/orders/"+receipt.getOrder().getId()))
                    .header("Cache-Control","private, no-store").body(receipt);
        }
        var session = PaymentSessionResponse.of(outcome.session(),
                outcome.session().orderId() == null ? null : payments.receiptOf(identity.getCurrentUserId(), outcome.session().paymentId()).orElse(null));
        return ResponseEntity.status(session.processing() ? 202 : 200)
                .location(URI.create("/api/me/checkout/payments/"+session.paymentId()))
                .header("Cache-Control","private, no-store").body(session);
    }
}

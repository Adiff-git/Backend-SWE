package com.example.demo.order.controller;

import com.example.demo.common.identity.CurrentUserIdProvider;
import com.example.demo.order.dto.request.CancelOrderRequest;
import com.example.demo.order.dto.response.CancellationRequestResponse;
import com.example.demo.order.dto.response.OrderPage;
import com.example.demo.order.dto.response.OrderDetailResponse;
import com.example.demo.order.service.OrderService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController @RequestMapping("/api/me/orders") @RequiredArgsConstructor
public class OrderController {
    private final CurrentUserIdProvider identity;
    private final OrderService service;
    private final com.example.demo.order.service.OrderCancellationService cancellations;
    private final OrderRequestReader reader;

    @GetMapping
    public ResponseEntity<OrderPage> listOrders(HttpServletRequest request) {
        return ResponseEntity.ok().header("Cache-Control","private, no-store")
                .body(service.listOrders(identity.getCurrentUserId(),reader.readList(request)));
    }

    @GetMapping("/{orderId}")
    public ResponseEntity<OrderDetailResponse> getOrder(@PathVariable String orderId, HttpServletRequest request) {
        reader.noQuery(request);
        reader.noBody(request);
        return ResponseEntity.ok().header("Cache-Control","private, no-store")
                .body(service.getOrder(identity.getCurrentUserId(),reader.readId(orderId)));
    }

    @Operation(summary = "Cancel a COD order or request cancellation of a paid VNPAY order",
            description = "Supply a nonblank reason for VNPAY. An approved VNPAY cancellation is credited to points.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(content = {
                    @Content(mediaType = "application/json", schema = @Schema(implementation = CancelOrderRequest.class)),
                    @Content(mediaType = "application/*+json", schema = @Schema(implementation = CancelOrderRequest.class))
            }))
    @ApiResponse(responseCode = "204", description = "COD order cancelled or cancellation replayed.", content = @Content)
    @ApiResponse(responseCode = "202", description = "VNPAY cancellation request is open.",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = CancellationRequestResponse.class)))
    @ApiResponse(responseCode = "200", description = "Previously approved VNPAY cancellation and points credit.",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = CancellationRequestResponse.class)))
    @ApiResponse(responseCode = "400", description = "Invalid input or required reason is missing.")
    @ApiResponse(responseCode = "401", description = "Authentication required.")
    @ApiResponse(responseCode = "403", description = "MANAGE_ORDER required.")
    @ApiResponse(responseCode = "404", description = "Order is missing or belongs to another customer.")
    @ApiResponse(responseCode = "409", description = "Current order state prevents cancellation.")
    @ApiResponse(responseCode = "415", description = "Unsupported request media type.")
    @PostMapping("/{orderId}/cancel")
    public ResponseEntity<?> cancelOrder(@PathVariable String orderId, HttpServletRequest request) throws HttpMediaTypeNotSupportedException {
        Long id = reader.readId(orderId);
        var outcome = cancellations.cancelOrRequest(identity.getCurrentUserId(),id,reader.readCancellation(request));
        int status = switch (outcome.kind()) {
            case CANCELLED -> 204;
            case REQUESTED -> 202;
            case REFUNDED -> 200;
        };
        var response = ResponseEntity.status(status).header("Cache-Control","private, no-store");
        return outcome.request() == null ? response.build() : response.body(outcome.request());
    }
}

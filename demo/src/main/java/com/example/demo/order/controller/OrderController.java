package com.example.demo.order.controller;

import com.example.demo.common.identity.CurrentUserIdProvider;
import com.example.demo.order.dto.response.OrderPage;
import com.example.demo.order.dto.response.OrderDetailResponse;
import com.example.demo.order.service.OrderService;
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

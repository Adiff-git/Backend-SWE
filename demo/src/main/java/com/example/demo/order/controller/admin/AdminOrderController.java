package com.example.demo.order.controller.admin;

import com.example.demo.common.identity.CurrentUserIdProvider;
import com.example.demo.order.controller.OrderRequestReader;
import com.example.demo.order.dto.response.AdminOrderResponse.Detail;
import com.example.demo.order.dto.response.AdminOrderResponse.Page;
import com.example.demo.order.service.impl.AdminOrderService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/orders")
@RequiredArgsConstructor
public class AdminOrderController {
    private static final String CACHE_POLICY = "private, no-store";
    private final AdminOrderService service;
    private final CurrentUserIdProvider identity;
    private final OrderRequestReader orders;
    private final AdminOrderRequestReader requests;

    @GetMapping
    public ResponseEntity<Page> list(HttpServletRequest request) {
        orders.noBody(request);
        return ResponseEntity.ok().header("Cache-Control", CACHE_POLICY).body(service.list(requests.filter(request)));
    }

    @GetMapping("/{orderId}")
    public ResponseEntity<Detail> detail(@PathVariable String orderId, HttpServletRequest request) {
        orders.noQuery(request);
        orders.noBody(request);
        return ResponseEntity.ok().header("Cache-Control", CACHE_POLICY).body(service.detail(orders.readId(orderId)));
    }

    @PatchMapping(path = "/{orderId}/status", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Void> process(@PathVariable String orderId, HttpServletRequest request) {
        orders.noQuery(request);
        service.process(identity.getCurrentUserId(), orders.readId(orderId), requests.status(request));
        return ResponseEntity.noContent().header("Cache-Control", CACHE_POLICY).build();
    }
}

package com.example.demo.order.controller.admin;

import com.example.demo.common.identity.CurrentUserIdProvider;
import com.example.demo.order.dto.response.CancellationRequestResponse;
import com.example.demo.order.exception.InvalidOrderRequestException;
import com.example.demo.order.repository.OrderCancellationRequestRepository;
import com.example.demo.order.service.OrderCancellationService;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Admin review of buyer cancellation requests for paid orders. Approval refunds to points; nothing calls the provider. */
@RestController @RequestMapping("/api/admin/order-cancellation-requests") @RequiredArgsConstructor
public class AdminCancellationRequestController {
    private static final String CACHE = "private, no-store";
    private static final Set<String> STATES = Set.of("REQUESTED", "REJECTED", "REFUNDED");
    private final OrderCancellationService service;
    private final CurrentUserIdProvider identity;
    private final JsonMapper json;

    @GetMapping
    public ResponseEntity<OrderCancellationRequestRepository.Page> list(@RequestParam(required = false) String status,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        if ((status != null && !STATES.contains(status)) || page < 0 || size < 1 || size > 100) throw new InvalidOrderRequestException();
        return ResponseEntity.ok().header("Cache-Control", CACHE).body(service.list(status, page, size));
    }

    @GetMapping("/{requestId}")
    public ResponseEntity<CancellationRequestResponse> detail(@PathVariable String requestId) {
        return ResponseEntity.ok().header("Cache-Control", CACHE).body(service.detail(id(requestId)));
    }

    @PostMapping("/{requestId}/approve")
    public ResponseEntity<CancellationRequestResponse> approve(@PathVariable String requestId, HttpServletRequest request) {
        noBody(request);
        return ResponseEntity.ok().header("Cache-Control", CACHE).body(service.approve(identity.getCurrentUserId(), id(requestId)));
    }

    @PostMapping("/{requestId}/reject")
    public ResponseEntity<CancellationRequestResponse> reject(@PathVariable String requestId, HttpServletRequest request) {
        return ResponseEntity.ok().header("Cache-Control", CACHE)
                .body(service.reject(identity.getCurrentUserId(), id(requestId), reason(request)));
    }

    private static long id(String raw) {
        try { long id = Long.parseLong(raw); if (id < 1) throw new NumberFormatException(); return id; }
        catch (NumberFormatException e) { throw new com.example.demo.order.exception.OrderNotFoundException(); }
    }

    private static void noBody(HttpServletRequest request) {
        try { if (request.getInputStream().readAllBytes().length > 0) throw new InvalidOrderRequestException(); }
        catch (IOException e) { throw new InvalidOrderRequestException(); }
    }

    /** An optional body of the form {"reason": "..."}. */
    private String reason(HttpServletRequest request) {
        try {
            byte[] body = request.getInputStream().readAllBytes();
            if (body.length == 0) return null;
            JsonNode node = json.readTree(body);
            if (!node.isObject() || node.size() > 1 || (node.size() == 1 && !node.has("reason"))) throw new InvalidOrderRequestException();
            JsonNode reason = node.get("reason");
            if (reason == null || reason.isNull()) return null;
            if (!reason.isString()) throw new InvalidOrderRequestException();
            return reason.asString();
        } catch (IOException | tools.jackson.core.JacksonException e) { throw new InvalidOrderRequestException(); }
    }
}

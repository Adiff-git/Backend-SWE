package com.example.demo.points.controller;

import com.example.demo.common.identity.CurrentUserIdProvider;
import com.example.demo.points.dto.PointsResponse;
import com.example.demo.points.service.PointWalletService;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Admins can view a balance and record a cash-out. There is deliberately no endpoint that adds or adjusts points.
 * Authorization is the existing admin customer-management rule (the {@code ROLE_ADMIN} authority).
 */
@RestController
@RequiredArgsConstructor
public class AdminPointsController {
    private static final String CACHE = "private, no-store";
    private final CurrentUserIdProvider identity;
    private final PointWalletService wallet;
    private final PointsRequestReader requests;

    @Operation(summary = "A customer's points balance and ledger, newest first")
    @GetMapping("/api/admin/users/{userId}/points")
    public ResponseEntity<PointsResponse.AdminView> view(@PathVariable String userId, HttpServletRequest request) {
        long id = requests.id(userId);
        var paging = requests.page(request);
        var snapshot = wallet.view(id, paging.page(), paging.size());
        var page = snapshot.ledger();
        return ResponseEntity.ok().header("Cache-Control", CACHE).body(new PointsResponse.AdminView(id, snapshot.balance(),
                new PointsResponse.Page<>(page.items().stream().map(PointsResponse.AdminEntry::of).toList(),
                        page.page(), page.size(), page.totalElements(),
                        (page.totalElements() + page.size() - 1) / page.size())));
    }

    @Operation(summary = "Record cash handed to a customer at a store and deduct it from their points",
            description = "Requires an Idempotency-Key header and a note (at most 500 code points).")
    @PostMapping("/api/admin/users/{userId}/points/cash-out")
    public ResponseEntity<PointsResponse.AdminEntry> cashOut(@PathVariable String userId, HttpServletRequest request) {
        long id = requests.id(userId);
        String key = requests.key(request);
        var command = requests.cashOut(request);
        var entry = wallet.cashOut(identity.getCurrentUserId(), id, command.amountVnd(), command.note(), key);
        return ResponseEntity.ok().header("Cache-Control", CACHE).body(PointsResponse.AdminEntry.of(entry));
    }

    /** Anything else under the points path, such as a manual adjustment, does not exist. Never add a handler for it. */
    @io.swagger.v3.oas.annotations.Hidden
    @org.springframework.web.bind.annotation.RequestMapping("/api/admin/users/{userId}/points/**")
    public ResponseEntity<Void> noSuchPointsOperation() {
        return ResponseEntity.notFound().header("Cache-Control", CACHE).build();
    }
}

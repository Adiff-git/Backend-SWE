package com.example.demo.points.controller;

import com.example.demo.common.identity.CurrentUserIdProvider;
import com.example.demo.points.dto.PointsResponse;
import com.example.demo.points.service.PointWalletService;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class PointsController {
    private static final String CACHE = "private, no-store";
    private final CurrentUserIdProvider identity;
    private final PointWalletService wallet;
    private final PointsRequestReader requests;

    @Operation(summary = "The buyer's points balance", description = "Requires MANAGE_CHECKOUT. 1 point = 1 VND.")
    @GetMapping("/api/me/points")
    public ResponseEntity<PointsResponse.Balance> balance(HttpServletRequest request) {
        requests.noInput(request);
        return ResponseEntity.ok().header("Cache-Control", CACHE)
                .body(new PointsResponse.Balance(wallet.balance(identity.getCurrentUserId())));
    }

    @Operation(summary = "The buyer's points ledger, newest first", description = "Requires MANAGE_CHECKOUT.")
    @GetMapping("/api/me/points/ledger")
    public ResponseEntity<PointsResponse.Page<PointsResponse.BuyerEntry>> ledger(HttpServletRequest request) {
        var paging = requests.page(request);
        var page = wallet.ledger(identity.getCurrentUserId(), paging.page(), paging.size());
        return ResponseEntity.ok().header("Cache-Control", CACHE).body(new PointsResponse.Page<>(
                page.items().stream().map(PointsResponse.BuyerEntry::of).toList(), page.page(), page.size(),
                page.totalElements(), (page.totalElements() + page.size() - 1) / page.size()));
    }
}

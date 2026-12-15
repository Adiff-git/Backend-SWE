package com.example.demo.behavior;

import com.example.demo.common.identity.CurrentUserIdProvider;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
public class RecentlyViewedController {
    private static final Set<String> ALLOWED = Set.of("page", "size");
    private final RecentlyViewedService service;
    private final CurrentUserIdProvider identity;

    @GetMapping("/api/me/recently-viewed")
    @Operation(summary = "Retrieve recently viewed published products for the current Customer (UC-018)")
    public ResponseEntity<RecentlyViewedResponse.Page> recentlyViewed(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "12") int size,
            @RequestParam MultiValueMap<String, String> parameters) {
        parameters.forEach((key, values) -> {
            if (!ALLOWED.contains(key) || values.size() != 1) {
                throw new BehaviorException(400, "Unsupported or duplicate parameter");
            }
        });
        return ResponseEntity.ok()
                .header("Cache-Control", "private, no-store")
                .body(service.list(identity.getCurrentUserId(), page, size));
    }
}

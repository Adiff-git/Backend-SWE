package com.example.demo.store.controller;

import com.example.demo.store.dto.response.StoreSettingsResponse;
import com.example.demo.store.service.StoreSettingsService;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Public storefront reads of the saved store configuration. */
@RestController
@RequiredArgsConstructor
public class StorefrontController {
    private static final String CACHE_POLICY = "no-store";
    private final StoreSettingsService service;

    @Operation(summary = "Store profile, active branches and shipping fee", description = "Public. Cache-Control is no-store.")
    @GetMapping("/api/store")
    public ResponseEntity<StoreSettingsResponse.Storefront> store() {
        return ResponseEntity.ok().header("Cache-Control", CACHE_POLICY).body(service.getStorefront());
    }

    @Operation(summary = "Homepage banners and featured products",
            description = "Public. Banners that are active and inside their display window, with temporary image URLs;"
                    + " featured products that are still published, in saved order. Cache-Control: no-store.")
    @GetMapping("/api/homepage")
    public ResponseEntity<StoreSettingsResponse.Homepage> homepage() {
        return ResponseEntity.ok().header("Cache-Control", CACHE_POLICY).body(service.getHomepage());
    }
}

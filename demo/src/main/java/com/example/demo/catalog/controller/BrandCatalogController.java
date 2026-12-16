package com.example.demo.catalog.controller;

import com.example.demo.catalog.dto.response.BrandListItem;
import com.example.demo.catalog.exception.InvalidCatalogRequestException;
import com.example.demo.catalog.service.CatalogDiscoveryService;
import io.swagger.v3.oas.annotations.Operation;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/brands")
public class BrandCatalogController {
    private static final Pattern CANONICAL_UUID = Pattern.compile(
            "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    private final CatalogDiscoveryService discovery;

    @GetMapping
    @Operation(summary = "List storefront brands",
            description = "Returns brands that have at least one published product, optionally scoped to a category subtree.")
    public List<BrandListItem> listBrands(@RequestParam(required = false) String categoryId) {
        UUID parsedCategory = null;
        if (categoryId != null) {
            if (!CANONICAL_UUID.matcher(categoryId).matches()) {
                throw new InvalidCatalogRequestException("Invalid category identifier");
            }
            parsedCategory = UUID.fromString(categoryId);
        }
        return discovery.listPublicBrands(parsedCategory);
    }
}

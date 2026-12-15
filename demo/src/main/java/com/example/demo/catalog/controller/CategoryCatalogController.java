package com.example.demo.catalog.controller;

import com.example.demo.catalog.dto.response.CategoryFilterMetadataResponse;
import com.example.demo.catalog.dto.response.CategoryListItem;
import com.example.demo.catalog.exception.InvalidCatalogRequestException;
import com.example.demo.catalog.repository.CategoryRepository;
import com.example.demo.catalog.service.CatalogDiscoveryService;
import io.swagger.v3.oas.annotations.Operation;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/categories")
public class CategoryCatalogController {
    private static final Pattern CANONICAL_UUID = Pattern.compile(
            "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    private final CategoryRepository categories;
    private final CatalogDiscoveryService discovery;

    @GetMapping
    @Operation(summary = "List storefront categories",
            description = "Returns all categories sorted by name and ID. Use id as categoryId in GET /api/products.")
    public List<CategoryListItem> listCategories() {
        return categories.findStorefrontCategories();
    }

    @GetMapping("/{id}/filters")
    @Operation(summary = "Get category-aware filter metadata (brands, price range, technical specs)",
            description = "Returns available filter facets for published products in the category subtree.")
    public CategoryFilterMetadataResponse getCategoryFilters(@PathVariable String id) {
        if (!CANONICAL_UUID.matcher(id).matches()) {
            throw new InvalidCatalogRequestException("Invalid category identifier");
        }
        return discovery.getCategoryFilters(UUID.fromString(id));
    }
}

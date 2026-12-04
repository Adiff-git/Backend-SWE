package com.example.demo.catalog.controller;

import com.example.demo.catalog.dto.request.ProductComparisonRequest;
import com.example.demo.catalog.dto.response.ProductComparison;
import com.example.demo.catalog.service.ProductComparisonService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class ProductComparisonController {
    private final ProductComparisonService comparison;

    @Operation(summary = "Compare two to four published products in the same subcategory",
            description = "Guest access. Variant IDs may be omitted to select the lowest-priced enabled variant.")
    @ApiResponse(responseCode = "200", description = "Ordered products and aligned specification values")
    @ApiResponse(responseCode = "400", description = "Invalid selections or incompatible subcategories")
    @ApiResponse(responseCode = "404", description = "A selected public product or variant is unavailable")
    @PostMapping("/api/products/compare")
    public ProductComparison compare(@Valid @RequestBody ProductComparisonRequest request) {
        return comparison.compare(request);
    }
}

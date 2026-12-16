package com.example.demo.catalog.dto.response;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Category-aware filter metadata for storefront discovery sidebars (UC-014). */
public record CategoryFilterMetadataResponse(
        UUID categoryId,
        String categoryName,
        List<BrandListItem> brands,
        PriceBounds priceRange,
        List<SpecificationFacet> specifications) {

    public record PriceBounds(BigInteger min, BigInteger max, String currency) {}

    public record SpecificationFacet(
            String key,
            String type,
            String unit,
            Set<String> operators,
            List<String> values,
            BigDecimal minValue,
            BigDecimal maxValue) {}
}

package com.example.demo.catalog.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import lombok.Getter;

@Getter
public final class ProductSearchListingItem extends ProductListingItem {
    @JsonInclude(JsonInclude.Include.ALWAYS)
    @Schema(nullable = true, description = "Average rating rounded to two decimal places. Null without reviews.")
    private final BigDecimal averageRating;
    private final long reviewCount;
    @Schema(description = "Total units across all variants from completed orders.")
    private final long unitsSold;

    public ProductSearchListingItem(ProductListingItem item, BigDecimal averageRating, long reviewCount, long unitsSold) {
        super(item.getId(), item.getName(), item.getCategory(), item.getPrimaryImageUrl(),
                item.getDisplayPrice(), item.getRepresentativeVariantId(), item.getAvailability(),
                item.getPricing(), item.getPriceRange());
        this.averageRating = averageRating;
        this.reviewCount = reviewCount;
        this.unitsSold = unitsSold;
    }
}

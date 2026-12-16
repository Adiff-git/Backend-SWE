package com.example.demo.behavior;

import com.example.demo.catalog.dto.response.ProductListingItem;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;

/** Hydrated recently viewed products page for an authenticated Customer (UC-018). */
public final class RecentlyViewedResponse {
    private RecentlyViewedResponse() {}

    @Schema(name = "RecentlyViewedItem")
    public record Item(ProductListingItem product, Instant viewedAt) {}

    @Schema(name = "RecentlyViewedPage")
    public record Page(List<Item> items, int page, int size, long totalElements, long totalPages) {}
}

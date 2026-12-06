package com.example.demo.catalog.dto.response;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public final class ProductPage {
	@ArraySchema(schema = @Schema(implementation = ProductSearchListingItem.class))
	private final List<? extends ProductSummary> items;
	private final int page;
	private final int size;
	private final long totalItems;
	private final int totalPages;
}

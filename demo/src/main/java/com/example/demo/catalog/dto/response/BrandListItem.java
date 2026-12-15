package com.example.demo.catalog.dto.response;

import java.util.UUID;

/** Public storefront brand summary for filter controls. */
public record BrandListItem(UUID id, String code, String name) {
}

package com.example.demo.catalog.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

public record CategoryListItem(
        UUID id,
        String name,
        @JsonInclude(JsonInclude.Include.ALWAYS)
        @Schema(description = "Parent category ID. Null for a root category.", nullable = true)
        UUID parentCategoryId) {
}

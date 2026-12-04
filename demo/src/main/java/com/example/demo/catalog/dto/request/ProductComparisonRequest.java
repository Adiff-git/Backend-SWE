package com.example.demo.catalog.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import lombok.Value;

@Value
public class ProductComparisonRequest {
    private static final String UUID_FORMAT = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";

    @NotNull @Size(min = 2, max = 4)
    List<@NotNull @Valid Item> items;

    @Value
    public static class Item {
        @NotNull @Pattern(regexp = UUID_FORMAT) String productId;
        @Pattern(regexp = UUID_FORMAT) String variantId;
    }
}

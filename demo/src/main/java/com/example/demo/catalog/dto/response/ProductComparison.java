package com.example.demo.catalog.dto.response;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import lombok.Value;

@Value
public class ProductComparison {
    List<Column> products;
    List<Attribute> attributes;

    @Value
    public static class Column {
        UUID productId;
        UUID variantId;
        String sku;
        String name;
        BrandSummary brand;
        CategorySummary category;
        CategorySummary parentCategory;
        String primaryImageUrl;
        SellingPrice originalPrice;
        SellingPrice sellingPrice;
        String stockStatus;
        @lombok.With BigDecimal averageRating;
        @lombok.With long reviewCount;
    }

    @Value
    public static class Attribute {
        String key;
        String label;
        List<Cell> values;
    }

    @Value
    public static class Cell {
        Object raw;
        BigDecimal amount;
        String unit;
    }
}

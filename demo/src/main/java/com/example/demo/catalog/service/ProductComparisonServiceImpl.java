package com.example.demo.catalog.service;

import com.example.demo.catalog.converter.ProductComparisonConverter;
import com.example.demo.catalog.converter.VariantPricingConverter;
import com.example.demo.catalog.dto.request.ProductComparisonRequest;
import com.example.demo.catalog.dto.response.BrandSummary;
import com.example.demo.catalog.dto.response.CategorySummary;
import com.example.demo.catalog.dto.response.ProductComparison;
import com.example.demo.catalog.dto.response.ProductSummary;
import com.example.demo.catalog.dto.response.VariantPricing;
import com.example.demo.catalog.exception.InvalidCatalogRequestException;
import com.example.demo.catalog.exception.ProductNotFoundException;
import com.example.demo.catalog.repository.CatalogDetailVariantRow;
import com.example.demo.catalog.repository.ProductRepository;
import com.example.demo.catalog.repository.ProductVariantRepository;
import com.example.demo.inventory.dto.response.InventoryAvailability;
import com.example.demo.inventory.service.InventoryService;
import com.example.demo.review.service.ReviewStatisticsService;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ProductComparisonServiceImpl implements ProductComparisonService {
    private final ProductCatalogService catalog;
    private final ProductRepository products;
    private final ProductVariantRepository variants;
    private final InventoryService inventory;
    private final ReviewStatisticsService reviews;
    private final VariantPricingConverter pricing;
    private final ProductComparisonConverter comparison;
    private final Clock clock;

    @Override
    @Transactional
    public ProductComparison compare(ProductComparisonRequest request) {
        Map<UUID, UUID> selections = new LinkedHashMap<>();
        for (ProductComparisonRequest.Item item : request.getItems()) {
            UUID id = UUID.fromString(item.getProductId());
            if (selections.containsKey(id)) throw new InvalidCatalogRequestException("Duplicate comparison product");
            selections.put(id, item.getVariantId() == null ? null : UUID.fromString(item.getVariantId()));
        }
        List<UUID> ids = List.copyOf(selections.keySet());
        // Reuse the publication locks and primary-image signing used by catalog summaries.
        Map<UUID, ProductSummary> summaries = catalog.getProductSummaries(ids);
        if (summaries.size() != ids.size()) throw new ProductNotFoundException();
        Map<UUID, ProductRepository.ComparisonProduct> metadata = products.findComparisonProducts(ids).stream()
                .collect(Collectors.toMap(ProductRepository.ComparisonProduct::getId, Function.identity()));
        if (metadata.size() != ids.size()) throw new ProductNotFoundException();
        if (metadata.values().stream().map(ProductRepository.ComparisonProduct::getCategoryId).distinct().count() != 1) {
            throw new InvalidCatalogRequestException("Comparison products must share the same subcategory");
        }
        Map<UUID, CatalogDetailVariantRow> resolved = variants.findComparisonVariants(selections,
                clock.instant().truncatedTo(ChronoUnit.MICROS)).stream()
                .collect(Collectors.toMap(row -> row.pricing().productId(), Function.identity()));
        if (resolved.size() != ids.size()) throw new ProductNotFoundException();
        List<CatalogDetailVariantRow> ordered = ids.stream().map(resolved::get).toList();
        Map<UUID, InventoryAvailability> stocks = inventory.getAvailability(
                ordered.stream().map(row -> row.pricing().variantId()).toList());
        Map<UUID, ReviewStatisticsService.Rating> ratings = reviews.getRatingsForPublishedProducts(ids);
        List<ProductComparison.Column> columns = new ArrayList<>();
        for (UUID id : ids) {
            ProductRepository.ComparisonProduct product = metadata.get(id);
            CatalogDetailVariantRow row = resolved.get(id);
            UUID variant = row.pricing().variantId();
            VariantPricing price = pricing.toPricing(row.pricing());
            InventoryAvailability stock = stocks.get(variant);
            ReviewStatisticsService.Rating rating = ratings.get(id);
            columns.add(new ProductComparison.Column(id, variant, row.pricing().sku(), product.getName(),
                    product.getBrandId() == null ? null : new BrandSummary(product.getBrandId(), product.getBrandCode(), product.getBrandName()),
                    new CategorySummary(product.getCategoryId(), product.getCategoryName()),
                    product.getParentId() == null ? null : new CategorySummary(product.getParentId(), product.getParentName()),
                    summaries.get(id).getPrimaryImageUrl(), price.getOriginalPrice(), price.getEffectivePrice(),
                    stock == null ? null : stock.getStatus(), rating == null ? null : rating.average(),
                    rating == null ? 0 : rating.count()));
        }
        return new ProductComparison(List.copyOf(columns), comparison.attributes(ordered));
    }
}

package com.example.demo.comparison.service;

import com.example.demo.catalog.dto.request.ProductComparisonRequest;
import com.example.demo.catalog.dto.response.ProductComparison;
import com.example.demo.catalog.service.ProductComparisonService;
import com.example.demo.review.service.ReviewStatisticsService;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Composes the public catalog projection with review statistics without coupling the two domains. */
@Service
@RequiredArgsConstructor
public class ComparisonServiceImpl implements ComparisonService {
    private final ProductComparisonService catalog;
    private final ReviewStatisticsService reviews;

    @Override
    @Transactional
    public ProductComparison compare(ProductComparisonRequest request) {
        ProductComparison comparison = catalog.compare(request);
        Map<UUID, ReviewStatisticsService.Rating> ratings = reviews.getRatingsForPublishedProducts(
                comparison.getProducts().stream().map(ProductComparison.Column::getProductId).toList());
        List<ProductComparison.Column> columns = comparison.getProducts().stream().map(column -> {
            ReviewStatisticsService.Rating rating = ratings.get(column.getProductId());
            return rating == null ? column : column.withAverageRating(rating.average()).withReviewCount(rating.count());
        }).toList();
        return new ProductComparison(columns, comparison.getAttributes());
    }
}

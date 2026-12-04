package com.example.demo.review.service;

import com.example.demo.review.dto.response.ProductRatingSummary;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;

public interface ReviewStatisticsService {
    ProductRatingSummary getSummary(UUID product);
    Map<UUID, Rating> getRatingsForPublishedProducts(Collection<UUID> products);
    record Rating(long count, BigDecimal average) {}
}

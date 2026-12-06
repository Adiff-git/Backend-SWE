package com.example.demo.review.dto.response;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public record OwnedReviewItem(Long id, UUID productId, String purchasedProductName, Long orderId,
        Map<String, String> purchasedOptions, int rating, String comment, List<ReviewImageResponse> images,
        Instant createdAt, Instant updatedAt) {}

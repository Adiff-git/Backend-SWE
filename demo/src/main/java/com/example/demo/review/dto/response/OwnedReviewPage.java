package com.example.demo.review.dto.response;

import java.util.List;

public record OwnedReviewPage(List<OwnedReviewItem> items, int page, int size, long totalElements, long totalPages) {}

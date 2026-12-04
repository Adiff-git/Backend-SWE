package com.example.demo.comparison.service;

import com.example.demo.catalog.dto.request.ProductComparisonRequest;
import com.example.demo.catalog.dto.response.ProductComparison;

public interface ComparisonService {
    ProductComparison compare(ProductComparisonRequest request);
}

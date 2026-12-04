package com.example.demo.catalog.service;

import com.example.demo.catalog.dto.request.ProductComparisonRequest;
import com.example.demo.catalog.dto.response.ProductComparison;

public interface ProductComparisonService {
    ProductComparison compare(ProductComparisonRequest request);
}

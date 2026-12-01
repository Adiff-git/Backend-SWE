package com.example.demo.order.dto.request;

import java.time.Instant;
import java.util.UUID;

public record AdminSalesRequest(Instant from, Instant to, int page, int size, Sort sort, UUID categoryId, String query) {
    public enum Sort { UNITS, VALUE }
}

package com.example.demo.order.dto.request;

import java.time.Instant;
import java.time.ZoneId;
import java.util.UUID;

public record AdminSalesStatisticsRequest(
        Instant from,
        Instant to,
        int page,
        int size,
        AdminSalesRequest.Sort sort,
        UUID categoryId,
        String query,
        ZoneId timezone,
        boolean compare) {
}

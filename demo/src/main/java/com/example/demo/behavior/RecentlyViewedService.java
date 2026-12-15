package com.example.demo.behavior;

import com.example.demo.catalog.dto.response.ProductListingItem;
import com.example.demo.recommendation.RecommendationHydrator;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Retrieves deduplicated recently viewed published products for a Customer by reusing
 * {@code user_behavior_events} (PRODUCT_VIEW, 90-day retention) and hydrating live catalog cards.
 */
@Service
@RequiredArgsConstructor
public class RecentlyViewedService {
    private final JdbcClient jdbc;
    private final RecommendationHydrator hydrator;
    private final Clock clock;

    public RecentlyViewedResponse.Page list(long customerId, int page, int size) {
        if (page < 0 || page > 100_000) throw new BehaviorException(400, "Invalid page");
        if (size < 1 || size > 50) throw new BehaviorException(400, "Invalid size");

        Instant cutoff = clock.instant().minus(BehaviorService.RETENTION);
        long offset = (long) page * size;

        record ViewedRow(UUID productId, Instant viewedAt, long total) {}
        List<ViewedRow> rows = jdbc.sql("""
                WITH latest_views AS (
                    SELECT e.product_id, MAX(e.occurred_at) AS viewed_at
                    FROM user_behavior_events e
                    JOIN products p ON p.id = e.product_id
                    WHERE e.customer_id = :customerId
                      AND e.event_type = 'PRODUCT_VIEW'
                      AND e.product_id IS NOT NULL
                      AND e.occurred_at >= :cutoff
                      AND p.status = 'PUBLISHED'
                    GROUP BY e.product_id
                )
                SELECT product_id, viewed_at, COUNT(*) OVER() AS total
                FROM latest_views
                ORDER BY viewed_at DESC, product_id ASC
                LIMIT :size OFFSET :offset
                """)
                .param("customerId", customerId)
                .param("cutoff", cutoff.atOffset(ZoneOffset.UTC))
                .param("size", size)
                .param("offset", offset)
                .query((rs, idx) -> new ViewedRow(
                        rs.getObject("product_id", UUID.class),
                        rs.getObject("viewed_at", OffsetDateTime.class).toInstant(),
                        rs.getLong("total")))
                .list();

        long total;
        if (!rows.isEmpty()) {
            total = rows.getFirst().total();
        } else if (offset > 0) {
            total = jdbc.sql("""
                    SELECT COUNT(DISTINCT e.product_id)
                    FROM user_behavior_events e
                    JOIN products p ON p.id = e.product_id
                    WHERE e.customer_id = :customerId
                      AND e.event_type = 'PRODUCT_VIEW'
                      AND e.product_id IS NOT NULL
                      AND e.occurred_at >= :cutoff
                      AND p.status = 'PUBLISHED'
                    """)
                    .param("customerId", customerId)
                    .param("cutoff", cutoff.atOffset(ZoneOffset.UTC))
                    .query(Long.class)
                    .single();
        } else {
            total = 0L;
        }

        if (rows.isEmpty()) {
            long pages = total / size + (total % size == 0 ? 0 : 1);
            return new RecentlyViewedResponse.Page(List.of(), page, size, total, pages);
        }

        List<UUID> orderedIds = rows.stream().map(ViewedRow::productId).toList();
        Map<UUID, Instant> viewedAtById = new LinkedHashMap<>();
        for (ViewedRow row : rows) {
            viewedAtById.put(row.productId(), row.viewedAt());
        }

        List<ProductListingItem> hydrated = hydrator.hydrate(orderedIds, orderedIds.size());
        List<RecentlyViewedResponse.Item> items = new ArrayList<>(hydrated.size());
        for (ProductListingItem product : hydrated) {
            Instant viewedAt = viewedAtById.get(product.getId());
            if (viewedAt != null) {
                items.add(new RecentlyViewedResponse.Item(product, viewedAt));
            }
        }
        long pages = total / size + (total % size == 0 ? 0 : 1);
        return new RecentlyViewedResponse.Page(List.copyOf(items), page, size, total, pages);
    }
}

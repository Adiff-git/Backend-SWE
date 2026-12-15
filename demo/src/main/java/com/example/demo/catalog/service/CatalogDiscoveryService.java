package com.example.demo.catalog.service;

import com.example.demo.catalog.dto.response.BrandListItem;
import com.example.demo.catalog.dto.response.CategoryFilterMetadataResponse;
import com.example.demo.catalog.dto.response.CategoryFilterMetadataResponse.PriceBounds;
import com.example.demo.catalog.dto.response.CategoryFilterMetadataResponse.SpecificationFacet;
import com.example.demo.catalog.exception.CategoryNotFoundException;
import com.example.demo.catalog.repository.CatalogApplicabilitySql;
import com.example.demo.catalog.search.SpecificationFilterRegistry;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Public storefront discovery queries: available brands and category-aware filter facets. */
@Service
@RequiredArgsConstructor
public class CatalogDiscoveryService {
    private final JdbcClient jdbc;
    private final Clock clock;
    private final SpecificationFilterRegistry registry = new SpecificationFilterRegistry();

    @Transactional(readOnly = true)
    public List<BrandListItem> listPublicBrands(UUID categoryId) {
        if (categoryId == null) {
            return jdbc.sql("""
                    SELECT DISTINCT b.id, b.code, b.name
                    FROM brands b
                    JOIN products p ON p.brand_id = b.id
                    WHERE p.status = 'PUBLISHED'
                    ORDER BY b.name ASC, b.id ASC
                    """)
                    .query((rs, idx) -> new BrandListItem(
                            rs.getObject("id", UUID.class),
                            rs.getString("code"),
                            rs.getString("name")))
                    .list();
        }
        return jdbc.sql("""
                WITH RECURSIVE category_scope(id) AS (
                    SELECT id FROM categories WHERE id = :categoryId
                    UNION
                    SELECT c.id FROM categories c JOIN category_scope s ON c.parent_category_id = s.id
                )
                SELECT DISTINCT b.id, b.code, b.name
                FROM brands b
                JOIN products p ON p.brand_id = b.id
                WHERE p.status = 'PUBLISHED'
                  AND p.category_id IN (SELECT id FROM category_scope)
                ORDER BY b.name ASC, b.id ASC
                """)
                .param("categoryId", categoryId)
                .query((rs, idx) -> new BrandListItem(
                        rs.getObject("id", UUID.class),
                        rs.getString("code"),
                        rs.getString("name")))
                .list();
    }

    @Transactional(readOnly = true)
    public CategoryFilterMetadataResponse getCategoryFilters(UUID categoryId) {
        String categoryName = jdbc.sql("SELECT name FROM categories WHERE id = :id")
                .param("id", categoryId)
                .query(String.class)
                .optional()
                .orElseThrow(CategoryNotFoundException::new);

        List<BrandListItem> brands = listPublicBrands(categoryId);

        var now = clock.instant().atOffset(ZoneOffset.UTC);
        PriceBounds priceBounds = jdbc.sql("""
                WITH RECURSIVE category_scope(id) AS (
                    SELECT id FROM categories WHERE id = :categoryId
                    UNION
                    SELECT c.id FROM categories c JOIN category_scope s ON c.parent_category_id = s.id
                )
                SELECT MIN(catalog_effective_price_v1(v.base_price, d.percentage, d.enabled, d.starts_at, d.ends_at, CAST(:now AS TIMESTAMPTZ))) AS min_price,
                       MAX(catalog_effective_price_v1(v.base_price, d.percentage, d.enabled, d.starts_at, d.ends_at, CAST(:now AS TIMESTAMPTZ))) AS max_price
                FROM products p
                JOIN product_variants v ON v.product_id = p.id AND v.enabled = true
                LEFT JOIN direct_discounts d ON d.id = p.direct_discount_id
                WHERE p.status = 'PUBLISHED'
                  AND p.category_id IN (SELECT id FROM category_scope)
                """)
                .param("categoryId", categoryId)
                .param("now", now)
                .query((rs, idx) -> {
                    BigDecimal min = rs.getBigDecimal("min_price");
                    BigDecimal max = rs.getBigDecimal("max_price");
                    return min == null || max == null
                            ? null
                            : new PriceBounds(min.toBigIntegerExact(), max.toBigIntegerExact(), "VND");
                })
                .single();

        Set<String> families = jdbc.sql("WITH RECURSIVE category_scope(id) AS ("
                + "SELECT id FROM categories WHERE id = :categoryId "
                + "UNION SELECT c.id FROM categories c JOIN category_scope s ON c.parent_category_id = s.id), "
                + CatalogApplicabilitySql.registryCtes()
                + " SELECT DISTINCT rc.family FROM registry_categories rc JOIN category_scope cs ON cs.id = rc.id")
                .param("categoryId", categoryId)
                .query(String.class)
                .set();

        List<SpecificationFilterRegistry.Definition> applicable = registry.definitions().values().stream()
                .filter(d -> d.categoryRoots().stream().map(r -> r.toLowerCase(Locale.ROOT)).anyMatch(families::contains))
                .sorted(Comparator.comparing(SpecificationFilterRegistry.Definition::key))
                .toList();

        List<SpecificationFacet> facets = new ArrayList<>(applicable.size());
        if (!applicable.isEmpty()) {
            Map<String, List<String>> textValues = new LinkedHashMap<>();
            Map<String, BigDecimal[]> numericBounds = new LinkedHashMap<>();
            Set<String> applicableKeys = applicable.stream().map(SpecificationFilterRegistry.Definition::key).collect(Collectors.toSet());

            jdbc.sql("""
                    WITH RECURSIVE category_scope(id) AS (
                        SELECT id FROM categories WHERE id = :categoryId
                        UNION
                        SELECT c.id FROM categories c JOIN category_scope s ON c.parent_category_id = s.id
                    )
                    SELECT kv.key AS spec_key, kv.value AS spec_val
                    FROM products p
                    JOIN product_variants v ON v.product_id = p.id AND v.enabled = true
                    CROSS JOIN LATERAL jsonb_each(v.technical_specifications -> 'values') AS kv(key, value)
                    WHERE p.status = 'PUBLISHED'
                      AND p.category_id IN (SELECT id FROM category_scope)
                      AND v.technical_specifications -> 'schema_version' = '1'::jsonb
                      AND jsonb_typeof(v.technical_specifications -> 'values') = 'object'
                    """)
                    .param("categoryId", categoryId)
                    .query((rs) -> {
                        String key = rs.getString("spec_key");
                        if (!applicableKeys.contains(key)) return;
                        String rawJson = rs.getString("spec_val");
                        if (rawJson == null) return;
                        var def = registry.definitions().get(key);
                        if ("text".equals(def.type()) && rawJson.startsWith("\"") && rawJson.endsWith("\"")) {
                            String val = rawJson.substring(1, rawJson.length() - 1).strip();
                            if (!val.isEmpty()) {
                                List<String> list = textValues.computeIfAbsent(key, k -> new ArrayList<>());
                                if (!list.contains(val)) list.add(val);
                            }
                        } else if ("quantity".equals(def.type()) && rawJson.startsWith("{")) {
                            try {
                                var node = tools.jackson.databind.json.JsonMapper.builder().build().readTree(rawJson);
                                if (node.has("value") && node.get("value").isNumber()
                                        && node.has("unit") && def.unit().equals(node.get("unit").asString())) {
                                    BigDecimal num = node.get("value").decimalValue();
                                    BigDecimal[] bounds = numericBounds.computeIfAbsent(key, k -> new BigDecimal[]{num, num});
                                    if (num.compareTo(bounds[0]) < 0) bounds[0] = num;
                                    if (num.compareTo(bounds[1]) > 0) bounds[1] = num;
                                }
                            } catch (RuntimeException ignored) {
                                // Skip malformed spec node.
                            }
                        }
                    });

            for (var def : applicable) {
                List<String> vals = textValues.getOrDefault(def.key(), List.of()).stream().sorted().toList();
                BigDecimal[] bounds = numericBounds.get(def.key());
                facets.add(new SpecificationFacet(
                        def.key(), def.type(), def.unit(), def.operators(),
                        "text".equals(def.type()) ? vals : List.of(),
                        bounds == null ? null : bounds[0],
                        bounds == null ? null : bounds[1]));
            }
        }

        return new CategoryFilterMetadataResponse(categoryId, categoryName, brands, priceBounds, List.copyOf(facets));
    }
}

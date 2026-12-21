package com.example.demo.catalog.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.demo.catalog.search.ProductSearchCriteria;
import com.example.demo.catalog.search.SpecificationFilterRegistry;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CatalogApplicabilitySqlTest {
    @Test
    void registryCtes_shouldMapLocalizedLabelsBeforeCheckingAmbiguityAndBoundaries() {
        assertThat(normalize(CatalogApplicabilitySql.registryCtes()))
                .contains("('Máy tính xách tay','laptop')", "('Máy tính bảng','tablet')",
                        "('Điện thoại thông minh','smartphone')", "('Phụ kiện máy tính','computer accessories')",
                        "catalog_search_safe_normalize_v2(c.name)=catalog_search_safe_normalize_v2(l.label)",
                        "GROUP BY family HAVING count(*)=1", "WHERE c.family=r.family OR c.family IS NULL");
    }

    @Test
    void projection_shouldUseOnlyV27Categories_andTheSameResolverAsSearch() {
        String projection = CatalogApplicabilitySql.projection();
        assertThat(projection).startsWith("WITH RECURSIVE ")
                .contains(CatalogApplicabilitySql.registryCtes())
                .endsWith("SELECT family, id AS category_id FROM registry_categories ORDER BY family, id");
        for (UUID category : new UUID[] {null, UUID.fromString("00000000-0000-0000-0000-000000000001")}) {
            String search = new CatalogSearchSql(new SpecificationFilterRegistry())
                    .compile(ProductSearchCriteria.builder().categoryId(category).build(), 0.3, false).sql();
            assertThat(search).contains(CatalogApplicabilitySql.registryCtes() + ", selected_products AS MATERIALIZED (");
        }
        assertThat(projection).doesNotContain("catalog_taxonomy_state", "enabled", "active", "last_restored_at",
                "expectedVersion", "FOR UPDATE", "FOR SHARE", "INSERT", "UPDATE", "DELETE");
    }

    private static String normalize(String sql) {
        return sql.replaceAll("\\s+", " ").trim();
    }
}

package com.example.demo.catalog.converter;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.demo.catalog.repository.CatalogDetailVariantRow;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ProductComparisonConverterTest {
    private final ProductComparisonConverter converter = new ProductComparisonConverter();

    @Test
    void preservesBinaryAndAmbiguousValuesAndAlignsMissingCells() {
        var attributes = converter.attributes(List.of(facts(Map.of(
                "physical_ram", "8 GiB", "installed_storage_gb", "1 TB", "internal_cost", 10)),
                facts(Map.of("physical_ram", "8-16 GB"))));
        assertThat(attributes).extracting(attribute -> attribute.getKey())
                .containsExactly("installed_storage_gb", "physical_ram");
        assertThat(attributes.getFirst().getValues().getFirst().getAmount()).isEqualByComparingTo(BigDecimal.valueOf(1000));
        assertThat(attributes.getFirst().getValues().get(1)).isNull();
        assertThat(attributes.getLast().getValues()).allSatisfy(cell -> assertThat(cell.getAmount()).isNull());
        assertThat(attributes.getLast().getValues()).extracting(cell -> cell.getRaw()).containsExactly("8 GiB", "8-16 GB");
    }

    private CatalogDetailVariantRow facts(Map<String, Object> values) {
        return new CatalogDetailVariantRow(null, Map.of("schema_version", 1, "values", values), Map.of());
    }
}

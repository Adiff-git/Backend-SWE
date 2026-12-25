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
                .containsExactly("installed_storage_gb", "physical_ram", "internal_cost");
        assertThat(attributes.getFirst().getValues().getFirst().getAmount()).isEqualByComparingTo(BigDecimal.valueOf(1000));
        assertThat(attributes.getFirst().getValues().get(1)).isNull();
        var ram = attributes.get(1);
        assertThat(ram.getValues()).allSatisfy(cell -> assertThat(cell.getAmount()).isNull());
        assertThat(ram.getValues()).extracting(cell -> cell.getRaw()).containsExactly("8 GiB", "8-16 GB");
        var cost = attributes.getLast();
        assertThat(cost.getLabel()).isEqualTo("Internal cost");
        assertThat(cost.getValues().getFirst().getRaw()).isEqualTo(10);
    }

    @Test
    void comparesFreeFormKeys() {
        var attributes = converter.attributes(List.of(
                facts(Map.of("cpu", "Intel i7", "ram", "16GB", "storage", "512GB",
                        "screen", Map.of("value", 14, "unit", "inch"))),
                facts(Map.of("cpu", "M2", "ram", "8GB", "storage", "256GB"))));
        assertThat(attributes).extracting(a -> a.getKey()).containsExactly("cpu", "ram", "screen", "storage");
        assertThat(attributes).extracting(a -> a.getLabel()).containsExactly("CPU", "RAM", "Screen", "Storage");
        var screen = attributes.get(2).getValues();
        assertThat(screen.getFirst().getAmount()).isEqualByComparingTo(BigDecimal.valueOf(14));
        assertThat(screen.getFirst().getUnit()).isEqualTo("inch");
        assertThat(screen.get(1)).isNull();
    }

    private CatalogDetailVariantRow facts(Map<String, Object> values) {
        return new CatalogDetailVariantRow(null, Map.of("schema_version", 1, "values", values), Map.of());
    }
}

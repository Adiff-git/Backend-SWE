package com.example.demo.catalog.converter;

import com.example.demo.catalog.dto.response.ProductComparison.Attribute;
import com.example.demo.catalog.dto.response.ProductComparison.Cell;
import com.example.demo.catalog.repository.CatalogDetailVariantRow;
import com.example.demo.catalog.search.SpecificationFilterRegistry;
import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

@Component
public class ProductComparisonConverter {
    private static final Pattern QUANTITY = Pattern.compile("([0-9]{1,12}(?:\\.[0-9]{1,8})?) *(GB|MB|TB|GiB|MiB|TiB|inch|in|cm|mm|Hz|kHz)");
    private static final Map<String, String> LABELS = Map.ofEntries(
            Map.entry("cpu_family", "CPU family"), Map.entry("cpu_model", "CPU"),
            Map.entry("gpu_model", "GPU"), Map.entry("physical_ram", "RAM"),
            Map.entry("installed_storage_gb", "Installed storage"), Map.entry("internal_storage", "Internal storage"),
            Map.entry("display_diagonal", "Display size"), Map.entry("display_resolution", "Resolution"),
            Map.entry("refresh_rate", "Refresh rate"), Map.entry("battery_capacity_mah", "Battery capacity"),
            Map.entry("operating_system", "Operating system"), Map.entry("connectivity", "Connectivity"),
            Map.entry("weight", "Weight"), Map.entry("dimensions", "Dimensions"),
            Map.entry("intended_usage", "Intended usage"), Map.entry("warranty", "Warranty"));
    private final SpecificationFilterRegistry registry = new SpecificationFilterRegistry();

    public List<Attribute> attributes(List<CatalogDetailVariantRow> variants) {
        List<Map<?, ?>> facts = variants.stream().map(this::facts).toList();
        // Canonical keys first (alphabetical), then free-form keys (alphabetical).
        Map<String, String> present = new TreeMap<>(Comparator
                .<String, Boolean>comparing(key -> !LABELS.containsKey(key)).thenComparing(Comparator.naturalOrder()));
        facts.forEach(values -> values.forEach((key, value) -> {
            if (key instanceof String name && value != null) present.putIfAbsent(name, LABELS.getOrDefault(name, label(name)));
        }));
        return present.entrySet().stream().map(entry -> new Attribute(entry.getKey(), entry.getValue(),
                facts.stream().map(values -> cell(entry.getKey(), values.get(entry.getKey()))).toList())).toList();
    }

    private static final java.util.Set<String> ACRONYMS =
            java.util.Set.of("cpu", "gpu", "ram", "rom", "ssd", "hdd", "os", "usb", "nfc", "hdmi");

    private String label(String key) {
        String text = java.util.Arrays.stream(key.split("_")).filter(word -> !word.isEmpty())
                .map(word -> ACRONYMS.contains(word.toLowerCase()) ? word.toUpperCase() : word)
                .collect(java.util.stream.Collectors.joining(" "));
        return text.isEmpty() ? key : Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }

    private Map<?, ?> facts(CatalogDetailVariantRow variant) {
        Map<String, Object> document = variant.specifications();
        return Integer.valueOf(1).equals(document.get("schema_version"))
                && document.get("values") instanceof Map<?, ?> facts ? facts : Map.of();
    }

    private Cell cell(String key, Object raw) {
        if (raw == null) return null;
        SpecificationFilterRegistry.Definition definition = registry.definitions().get(key);
        String expected = definition == null ? switch (key) {
            case "internal_storage" -> "GB";
            case "refresh_rate" -> "Hz";
            default -> null;
        } : definition.unit();
        if (expected == null) {
            // Free-form key: pass {value, unit} quantities through unconverted; never guess units for strings.
            if (!LABELS.containsKey(key) && raw instanceof Map<?, ?> q && q.get("value") instanceof Number n
                    && q.get("unit") instanceof String u) {
                return new Cell(raw, new BigDecimal(n.toString()).stripTrailingZeros(), u);
            }
            return new Cell(raw, null, null);
        }
        if (raw instanceof Map<?, ?> quantity && quantity.get("value") instanceof Number number
                && quantity.get("unit") instanceof String unit) {
            return quantity(raw, new BigDecimal(number.toString()), unit, expected);
        }
        if (raw instanceof String text) {
            Matcher match = QUANTITY.matcher(text.strip());
            if (match.matches()) return quantity(raw, new BigDecimal(match.group(1)), match.group(2), expected);
        }
        return new Cell(raw, null, null);
    }

    private Cell quantity(Object raw, BigDecimal amount, String unit, String expected) {
        if (amount.signum() <= 0 || ("inch".equals(expected) && "inch".equals(unit)
                && amount.compareTo(BigDecimal.valueOf(6088)) == 0)) return new Cell(raw, null, null);
        if (unit.equals(expected) || ("inch".equals(expected) && "in".equals(unit))) {
            return new Cell(raw, amount.stripTrailingZeros(), expected);
        }
        BigDecimal factor = switch (expected + ":" + unit) {
            case "GB:MB" -> new BigDecimal("0.001");
            case "GB:TB", "Hz:kHz" -> BigDecimal.valueOf(1000);
            default -> null;
        };
        return factor == null ? new Cell(raw, null, null)
                : new Cell(raw, amount.multiply(factor).stripTrailingZeros(), expected);
    }
}

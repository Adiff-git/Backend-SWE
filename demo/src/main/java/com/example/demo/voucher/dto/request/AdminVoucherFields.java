package com.example.demo.voucher.dto.request;

import com.example.demo.voucher.exception.AdminVoucherException;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.Set;
import org.springframework.stereotype.Component;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Component
@lombok.RequiredArgsConstructor
public class AdminVoucherFields {
    private static final Set<String> TEXT = Set.of("code", "title", "description", "discountType", "categoryId");
    private static final Set<String> TIME = Set.of("validFrom", "validUntil");
    private static final Set<String> MONEY = Set.of("discountValue", "minimumSubtotal", "maximumDiscount");
    private static final Set<String> LIMITS = Set.of("globalUsageLimit", "perCustomerUsageLimit");
    private static final Set<String> BOOLEANS = Set.of("enabled", "claimableByCode");
    private static final Set<String> FROZEN_EDITABLE = Set.of("title", "description", "claimableByCode");
    private static final Set<String> NULLABLE = Set.of("description", "validFrom", "validUntil",
            "maximumDiscount", "globalUsageLimit", "perCustomerUsageLimit", "categoryId");
    private static final JsonMapper INPUT = JsonMapper.builder(JsonFactory.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build())
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final JsonMapper json;

    public JsonNode body(byte[] bytes, String contentType) {
        try {
            if (contentType == null || !org.springframework.http.MediaType.APPLICATION_JSON.isCompatibleWith(
                    org.springframework.http.MediaType.parseMediaType(contentType))) {
                throw new AdminVoucherException(415, "JSON media type is required");
            }
        } catch (org.springframework.http.InvalidMediaTypeException failure) {
            throw new AdminVoucherException(415, "JSON media type is required");
        }
        if (bytes == null || bytes.length > 32 * 1024) throw invalid();
        try {
            JsonNode node = INPUT.readTree(bytes);
            if (node == null || !node.isObject()) throw invalid();
            return node;
        } catch (tools.jackson.core.JacksonException failure) {
            throw invalid();
        }
    }

    public AdminVoucherDefinition read(JsonNode input, AdminVoucherDefinition existing, boolean frozen) {
        if (!(input instanceof ObjectNode object) || object.isEmpty()) throw invalid();
        ObjectNode target = existing == null ? json.createObjectNode() : json.valueToTree(existing);
        if (existing == null) target.put("claimableByCode", false);
        for (String name : object.propertyNames()) {
            JsonNode node = object.get(name);
            if (existing != null && "enabled".equals(name)) throw invalid();
            if (frozen && !FROZEN_EDITABLE.contains(name)) {
                throw new AdminVoucherException(409,
                        "Only title, description and claimableByCode may change after issuance or redemption");
            }
            if (node.isNull() && NULLABLE.contains(name)) {
                target.set(name, node);
            } else if (TIME.contains(name) && node.isString()) {
                try {
                    Instant value = Instant.parse(node.asString()).truncatedTo(ChronoUnit.MICROS);
                    if (value.isBefore(Instant.parse("0001-01-01T00:00:00Z"))
                            || !value.isBefore(Instant.parse("+10000-01-01T00:00:00Z"))) throw invalid();
                    target.put(name, value.toString());
                } catch (DateTimeParseException failure) {
                    throw invalid();
                }
            } else if (MONEY.contains(name) && node.isNumber()) {
                target.put(name, node.decimalValue().stripTrailingZeros());
            } else if ((TEXT.contains(name) && node.isString())
                    || (LIMITS.contains(name) && node.isIntegralNumber() && node.canConvertToLong())
                    || (BOOLEANS.contains(name) && node.isBoolean())) {
                target.set(name, node);
            } else {
                throw invalid();
            }
        }
        try {
            return json.treeToValue(target, AdminVoucherDefinition.class);
        } catch (tools.jackson.core.JacksonException failure) {
            throw invalid();
        }
    }

    public boolean enabled(JsonNode body) {
        JsonNode value = onlyField(body, "enabled");
        if (!value.isBoolean()) throw invalid();
        return value.asBoolean();
    }

    public long customer(JsonNode body) {
        JsonNode value = onlyField(body, "customerId");
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.asLong() <= 0) throw invalid();
        return value.asLong();
    }

    private JsonNode onlyField(JsonNode body, String name) {
        if (!body.isObject() || body.size() != 1 || !body.has(name)) throw invalid();
        return body.get(name);
    }

    private AdminVoucherException invalid() {
        return new AdminVoucherException(400, "Invalid voucher request fields");
    }
}

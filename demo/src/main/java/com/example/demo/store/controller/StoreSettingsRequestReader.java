package com.example.demo.store.controller;

import com.example.demo.store.dto.request.StoreSettingsRequest;
import com.example.demo.store.exception.InvalidStoreSettingsException;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;
import org.springframework.stereotype.Component;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads the PUT body strictly: every property must be present (explicit null for empty optional
 * values), unknown properties and wrong JSON types are rejected with their JSON location.
 */
@Component
public class StoreSettingsRequestReader {
    private static final List<String> ROOT = List.of("expectedVersion", "store", "branches", "banners", "featuredProductIds");
    private static final List<String> ROOT_OPTIONAL = List.of("shippingFee", "paymentMethods");
    private static final List<String> PROFILE = List.of("name", "hotline", "email");
    private static final List<String> BRANCH = List.of("name", "address", "phone", "openingHours", "active");
    private static final List<String> BANNER = List.of("imageId", "title", "subtitle", "linkPath", "active", "startsAt", "endsAt");
    private static final List<String> PAYMENT_METHOD = List.of("code", "enabled");

    private final JsonMapper strict = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(tools.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    public StoreSettingsRequest read(byte[] body) {
        JsonNode root;
        try {
            root = body == null || body.length == 0 ? null : strict.readTree(body);
        } catch (RuntimeException malformed) {
            throw invalid("body", "must be a valid JSON object");
        }
        Errors errors = new Errors();
        if (!errors.object(root, "body", ROOT, ROOT_OPTIONAL)) throw errors.failure();

        JsonNode version = root.get("expectedVersion");
        long expectedVersion = 0;
        if (!version.isIntegralNumber() || !version.canConvertToLong() || version.longValue() < 0)
            errors.add("expectedVersion", "must be a non-negative integer");
        else expectedVersion = version.longValue();

        StoreSettingsRequest.Profile store = null;
        if (errors.object(root.get("store"), "store", PROFILE)) {
            JsonNode s = root.get("store");
            store = new StoreSettingsRequest.Profile(errors.string(s, "store.name", "name"),
                    errors.string(s, "store.hotline", "hotline"), errors.string(s, "store.email", "email"));
        }

        List<StoreSettingsRequest.Branch> branches = errors.array(root.get("branches"), "branches", 20, (node, at) ->
                !errors.object(node, at, BRANCH) ? null : new StoreSettingsRequest.Branch(
                        errors.string(node, at + ".name", "name"), errors.string(node, at + ".address", "address"),
                        errors.string(node, at + ".phone", "phone"),
                        errors.string(node, at + ".openingHours", "openingHours"),
                        errors.bool(node, at + ".active", "active")));

        List<StoreSettingsRequest.Banner> banners = errors.array(root.get("banners"), "banners", 10, (node, at) ->
                !errors.object(node, at, BANNER) ? null : new StoreSettingsRequest.Banner(
                        errors.uuid(node.get("imageId"), at + ".imageId"), errors.string(node, at + ".title", "title"),
                        errors.string(node, at + ".subtitle", "subtitle"),
                        errors.string(node, at + ".linkPath", "linkPath"), errors.bool(node, at + ".active", "active"),
                        errors.instant(node, at + ".startsAt", "startsAt"), errors.instant(node, at + ".endsAt", "endsAt")));

        List<UUID> featured = errors.array(root.get("featuredProductIds"), "featuredProductIds", 12, errors::uuid);

        Long shippingFee = null;
        if (root.has("shippingFee")) {
            JsonNode fee = root.get("shippingFee");
            if (!fee.isIntegralNumber() || !fee.canConvertToLong() || fee.longValue() < 0) {
                errors.add("shippingFee", "must be a non-negative integer");
            } else {
                shippingFee = fee.longValue();
            }
        }

        List<StoreSettingsRequest.PaymentMethodToggle> paymentMethods = null;
        if (root.has("paymentMethods")) {
            paymentMethods = errors.array(root.get("paymentMethods"), "paymentMethods", 20, (node, at) ->
                    !errors.object(node, at, PAYMENT_METHOD) ? null : new StoreSettingsRequest.PaymentMethodToggle(
                            errors.string(node, at + ".code", "code"),
                            errors.bool(node, at + ".enabled", "enabled")));
        }

        if (errors.any()) throw errors.failure();
        return new StoreSettingsRequest(expectedVersion, store, branches, banners, featured, shippingFee, paymentMethods);
    }

    private static InvalidStoreSettingsException invalid(String field, String message) {
        return new InvalidStoreSettingsException(Map.of(field, List.of(message)));
    }

    /** Collects field errors while walking the body. */
    private static final class Errors {
        private final Map<String, List<String>> fields = new LinkedHashMap<>();

        void add(String field, String message) {
            fields.computeIfAbsent(field, key -> new ArrayList<>()).add(message);
        }

        boolean any() {
            return !fields.isEmpty();
        }

        InvalidStoreSettingsException failure() {
            return new InvalidStoreSettingsException(fields);
        }

        boolean object(JsonNode node, String at, List<String> required) {
            return object(node, at, required, List.of());
        }

        boolean object(JsonNode node, String at, List<String> required, List<String> optional) {
            if (node == null || !node.isObject()) {
                add(at, "must be an object");
                return false;
            }
            boolean ok = true;
            for (String name : required)
                if (!node.has(name)) {
                    add(at.equals("body") ? name : at + "." + name, "is required (use null for no value)");
                    ok = false;
                }
            java.util.Set<String> allowed = new java.util.HashSet<>(required);
            allowed.addAll(optional);
            for (String name : node.propertyNames())
                if (!allowed.contains(name)) {
                    add(at.equals("body") ? name : at + "." + name, "is not a known property");
                    ok = false;
                }
            return ok;
        }

        <T> List<T> array(JsonNode node, String at, int max, BiFunction<JsonNode, String, T> item) {
            if (node == null || !node.isArray()) {
                add(at, "must be an array");
                return List.of();
            }
            if (node.size() > max) {
                add(at, "must contain at most " + max + " items");
                return List.of();
            }
            List<T> items = new ArrayList<>(node.size());
            for (int i = 0; i < node.size(); i++) items.add(item.apply(node.get(i), at + "[" + i + "]"));
            return items;
        }

        String string(JsonNode parent, String at, String name) {
            JsonNode node = parent.get(name);
            if (node.isNull()) return null;
            if (!node.isString()) {
                add(at, "must be a string or null");
                return null;
            }
            return node.stringValue();
        }

        Boolean bool(JsonNode parent, String at, String name) {
            JsonNode node = parent.get(name);
            if (!node.isBoolean()) {
                add(at, "must be true or false");
                return null;
            }
            return node.booleanValue();
        }

        UUID uuid(JsonNode node, String at) {
            if (node != null && node.isString()) {
                try {
                    UUID id = UUID.fromString(node.stringValue());
                    if (id.toString().equalsIgnoreCase(node.stringValue())) return id;
                } catch (IllegalArgumentException ignored) {
                    // Reported below.
                }
            }
            add(at, "must be a UUID");
            return null;
        }

        Instant instant(JsonNode parent, String at, String name) {
            JsonNode node = parent.get(name);
            if (node.isNull()) return null;
            if (node.isString()) {
                try {
                    return Instant.parse(node.stringValue());
                } catch (DateTimeParseException ignored) {
                    // Reported below.
                }
            }
            add(at, "must be an ISO-8601 instant such as 2026-12-24T00:00:00Z, or null");
            return null;
        }
    }
}

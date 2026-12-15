package com.example.demo.store.validator;

import com.example.demo.store.dto.request.StoreSettingsRequest;
import com.example.demo.store.dto.request.StoreSettingsRequest.Banner;
import com.example.demo.store.dto.request.StoreSettingsRequest.Branch;
import com.example.demo.store.dto.request.StoreSettingsRequest.PaymentMethodToggle;
import com.example.demo.store.dto.request.StoreSettingsRequest.Profile;
import com.example.demo.store.exception.InvalidStoreSettingsException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Business rules for a store settings replacement. Returns the request with text trimmed and
 * blank optional text turned into null, or throws with every field error found.
 */
@Component
public class StoreSettingsValidator {
    static final int NAME_MAX = 120;
    static final int ADDRESS_MAX = 300;
    static final int OPENING_HOURS_MAX = 120;
    static final int TITLE_MAX = 120;
    static final int SUBTITLE_MAX = 300;
    static final int LINK_PATH_MAX = 300;
    static final int EMAIL_MAX = 254;
    static final long MAX_SHIPPING_FEE_VND = 10_000_000L;
    private static final Pattern PAYMENT_CODE = Pattern.compile("[A-Z][A-Z0-9_]*");

    private static final Pattern PHONE = Pattern.compile("[0-9+ ().-]{6,20}");
    private static final Pattern EMAIL = Pattern.compile("[^@\\s]+@[^@\\s]+\\.[^@\\s]+");
    private static final Pattern LINK_PATH = Pattern.compile("/([^/\\\\\\s][^\\\\\\s]*)?");

    public StoreSettingsRequest normalize(StoreSettingsRequest request) {
        Map<String, List<String>> errors = new LinkedHashMap<>();
        Profile store = new Profile(
                text(errors, "store.name", request.store().name(), true, NAME_MAX),
                phone(errors, "store.hotline", request.store().hotline()),
                email(errors, "store.email", request.store().email()));

        List<Branch> branches = new ArrayList<>();
        for (int i = 0; i < request.branches().size(); i++) {
            Branch branch = request.branches().get(i);
            String at = "branches[" + i + "].";
            branches.add(new Branch(
                    text(errors, at + "name", branch.name(), true, NAME_MAX),
                    text(errors, at + "address", branch.address(), true, ADDRESS_MAX),
                    phone(errors, at + "phone", branch.phone()),
                    text(errors, at + "openingHours", branch.openingHours(), false, OPENING_HOURS_MAX),
                    branch.active()));
        }

        List<Banner> banners = new ArrayList<>();
        for (int i = 0; i < request.banners().size(); i++) {
            Banner banner = request.banners().get(i);
            String at = "banners[" + i + "].";
            if (banner.startsAt() != null && banner.endsAt() != null && !banner.endsAt().isAfter(banner.startsAt()))
                add(errors, at + "endsAt", "must be after startsAt");
            banners.add(new Banner(
                    banner.imageId(),
                    text(errors, at + "title", banner.title(), true, TITLE_MAX),
                    text(errors, at + "subtitle", banner.subtitle(), false, SUBTITLE_MAX),
                    linkPath(errors, at + "linkPath", banner.linkPath()),
                    banner.active(), banner.startsAt(), banner.endsAt()));
        }

        Set<UUID> seen = new HashSet<>();
        for (int i = 0; i < request.featuredProductIds().size(); i++)
            if (!seen.add(request.featuredProductIds().get(i)))
                add(errors, "featuredProductIds[" + i + "]", "is listed more than once");

        Long shippingFee = request.shippingFee();
        if (shippingFee != null && (shippingFee < 0 || shippingFee > MAX_SHIPPING_FEE_VND)) {
            add(errors, "shippingFee", "must be between 0 and " + MAX_SHIPPING_FEE_VND + " VND");
        }

        List<PaymentMethodToggle> paymentMethods = null;
        if (request.paymentMethods() != null) {
            if (request.paymentMethods().isEmpty()) {
                add(errors, "paymentMethods", "must contain at least one payment method");
            } else {
                paymentMethods = new ArrayList<>(request.paymentMethods().size());
                Set<String> seenCodes = new HashSet<>();
                boolean anyEnabled = false;
                for (int i = 0; i < request.paymentMethods().size(); i++) {
                    PaymentMethodToggle pm = request.paymentMethods().get(i);
                    String code = pm.code() == null ? null : pm.code().strip().toUpperCase(java.util.Locale.ROOT);
                    if (code == null || code.isEmpty() || !PAYMENT_CODE.matcher(code).matches()) {
                        add(errors, "paymentMethods[" + i + "].code", "must be a valid uppercase payment method code");
                    } else if (!seenCodes.add(code)) {
                        add(errors, "paymentMethods[" + i + "].code", "is listed more than once");
                    }
                    boolean enabled = Boolean.TRUE.equals(pm.enabled());
                    if (enabled) anyEnabled = true;
                    paymentMethods.add(new PaymentMethodToggle(code, enabled));
                }
                if (!anyEnabled) {
                    add(errors, "paymentMethods", "at least one payment method must remain enabled");
                }
            }
        }

        if (!errors.isEmpty()) throw new InvalidStoreSettingsException(errors);
        return new StoreSettingsRequest(request.expectedVersion(), store, List.copyOf(branches),
                List.copyOf(banners), List.copyOf(request.featuredProductIds()), shippingFee,
                paymentMethods == null ? null : List.copyOf(paymentMethods));
    }

    private static String text(Map<String, List<String>> errors, String field, String raw, boolean required, int max) {
        String value = raw == null ? null : raw.strip();
        if (value == null || value.isEmpty()) {
            if (required) add(errors, field, "is required");
            return null;
        }
        if (value.codePointCount(0, value.length()) > max) add(errors, field, "must be at most " + max + " characters");
        if (!plain(value)) add(errors, field, "must be plain text without control characters, < or >");
        return value;
    }

    private static String phone(Map<String, List<String>> errors, String field, String raw) {
        String value = text(errors, field, raw, false, 20);
        if (value != null && (!PHONE.matcher(value).matches() || value.chars().filter(Character::isDigit).count() < 6))
            add(errors, field, "must be 6-20 characters of digits, spaces and + ( ) . - with at least 6 digits");
        return value;
    }

    private static String email(Map<String, List<String>> errors, String field, String raw) {
        String value = text(errors, field, raw, false, EMAIL_MAX);
        if (value != null && !EMAIL.matcher(value).matches()) add(errors, field, "must be a valid email address");
        return value;
    }

    private static String linkPath(Map<String, List<String>> errors, String field, String raw) {
        String value = text(errors, field, raw, false, LINK_PATH_MAX);
        if (value != null && !LINK_PATH.matcher(value).matches())
            add(errors, field, "must be a storefront path starting with a single / without spaces or backslashes");
        return value;
    }

    private static boolean plain(String value) {
        return value.codePoints().noneMatch(c -> Character.isISOControl(c) || c == '<' || c == '>');
    }

    private static void add(Map<String, List<String>> errors, String field, String message) {
        errors.computeIfAbsent(field, key -> new ArrayList<>()).add(message);
    }
}

package com.example.demo.store.validator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.example.demo.store.dto.request.StoreSettingsRequest;
import com.example.demo.store.dto.request.StoreSettingsRequest.Banner;
import com.example.demo.store.dto.request.StoreSettingsRequest.Branch;
import com.example.demo.store.dto.request.StoreSettingsRequest.Profile;
import com.example.demo.store.exception.InvalidStoreSettingsException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class StoreSettingsValidatorTest {
    private final StoreSettingsValidator validator = new StoreSettingsValidator();
    private final UUID image = UUID.randomUUID();

    @Test
    void trimsTextAndTurnsBlankOptionalValuesIntoNull() {
        StoreSettingsRequest result = validator.normalize(request(
                new Profile("  Chạm Tech  ", " ", "  support@chamtech.vn "),
                List.of(new Branch(" Quận 1 ", " 12 Lê Lợi ", "", "  ", true)),
                List.of(new Banner(image, " Sale ", "  ", " /sale ", false, null, null)),
                List.of()));

        assertThat(result.store()).isEqualTo(new Profile("Chạm Tech", null, "support@chamtech.vn"));
        assertThat(result.branches().getFirst()).isEqualTo(new Branch("Quận 1", "12 Lê Lợi", null, null, true));
        assertThat(result.banners().getFirst().title()).isEqualTo("Sale");
        assertThat(result.banners().getFirst().subtitle()).isNull();
        assertThat(result.banners().getFirst().linkPath()).isEqualTo("/sale");
    }

    @Test
    void reportsEveryInvalidFieldWithItsLocation() {
        Instant start = Instant.parse("2026-12-20T00:00:00Z");
        InvalidStoreSettingsException failure = catchThrowableOfType(InvalidStoreSettingsException.class,
                () -> validator.normalize(request(
                        new Profile(" ", "12", "not-an-email"),
                        List.of(new Branch("a".repeat(121), "Addr", "+84 (28) 1234-5678", null, true)),
                        List.of(new Banner(image, "Ok", null, "//evil.example", true, start, start)),
                        List.of(image, image))));

        assertThat(failure.getStatus()).isEqualTo(400);
        assertThat(failure.getFieldErrors()).containsOnlyKeys("store.name", "store.hotline", "store.email",
                "branches[0].name", "banners[0].linkPath", "banners[0].endsAt", "featuredProductIds[1]");
    }

    @ParameterizedTest
    @ValueSource(strings = {"<script>", "line\nbreak", "tab\there", "a > b"})
    void rejectsMarkupAndControlCharacters(String title) {
        InvalidStoreSettingsException failure = catchThrowableOfType(InvalidStoreSettingsException.class,
                () -> validator.normalize(request(new Profile("Store", null, null), List.of(),
                        List.of(new Banner(image, title, null, null, true, null, null)), List.of())));

        assertThat(failure.getFieldErrors()).containsOnlyKeys("banners[0].title");
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://evil.example", "javascript:alert(1)", "//evil", "/a b", "/a\\b", "sale"})
    void rejectsLinksThatAreNotStorefrontPaths(String link) {
        InvalidStoreSettingsException failure = catchThrowableOfType(InvalidStoreSettingsException.class,
                () -> validator.normalize(request(new Profile("Store", null, null), List.of(),
                        List.of(new Banner(image, "Title", null, link, true, null, null)), List.of())));

        assertThat(failure.getFieldErrors()).containsOnlyKeys("banners[0].linkPath");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/", "/products", "/products/123?ref=home#top", "/khuyen-mai"})
    void acceptsStorefrontPaths(String link) {
        StoreSettingsRequest result = validator.normalize(request(new Profile("Store", "028 1234 5678", null),
                List.of(), List.of(new Banner(image, "Title", null, link, true, null, null)), List.of()));

        assertThat(result.banners().getFirst().linkPath()).isEqualTo(link);
    }

    @Test
    void validatesShippingFeeAndPaymentMethodToggles() {
        InvalidStoreSettingsException failure = catchThrowableOfType(InvalidStoreSettingsException.class,
                () -> validator.normalize(new StoreSettingsRequest(0, new Profile("Store", null, null),
                        List.of(), List.of(), List.of(), -100L,
                        List.of(new StoreSettingsRequest.PaymentMethodToggle("COD", false),
                                new StoreSettingsRequest.PaymentMethodToggle("VNPAY", false)))));

        assertThat(failure.getFieldErrors()).containsOnlyKeys("shippingFee", "paymentMethods");
    }

    @Test
    void normalizesValidShippingFeeAndPaymentMethods() {
        StoreSettingsRequest result = validator.normalize(new StoreSettingsRequest(0, new Profile("Store", null, null),
                List.of(), List.of(), List.of(), 0L,
                List.of(new StoreSettingsRequest.PaymentMethodToggle(" cod ", true),
                        new StoreSettingsRequest.PaymentMethodToggle("vnpay", false))));

        assertThat(result.shippingFee()).isEqualTo(0L);
        assertThat(result.paymentMethods()).containsExactly(
                new StoreSettingsRequest.PaymentMethodToggle("COD", true),
                new StoreSettingsRequest.PaymentMethodToggle("VNPAY", false));
    }

    private static StoreSettingsRequest request(Profile store, List<Branch> branches, List<Banner> banners,
            List<UUID> featured) {
        return new StoreSettingsRequest(0, store, branches, banners, featured);
    }
}

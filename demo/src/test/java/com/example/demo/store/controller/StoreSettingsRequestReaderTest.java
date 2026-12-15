package com.example.demo.store.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.example.demo.store.dto.request.StoreSettingsRequest;
import com.example.demo.store.exception.InvalidStoreSettingsException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class StoreSettingsRequestReaderTest {
    private final StoreSettingsRequestReader reader = new StoreSettingsRequestReader();
    private final UUID image = UUID.randomUUID();
    private final UUID product = UUID.randomUUID();

    @Test
    void readsACompleteBody() {
        StoreSettingsRequest request = reader.read(bytes("""
                {"expectedVersion":3,"store":{"name":"Store","hotline":null,"email":null},
                 "branches":[{"name":"B","address":"A","phone":null,"openingHours":null,"active":false}],
                 "banners":[{"imageId":"%s","title":"T","subtitle":null,"linkPath":"/x","active":true,
                   "startsAt":"2026-12-20T00:00:00Z","endsAt":null}],
                 "featuredProductIds":["%s"]}
                """.formatted(image, product)));

        assertThat(request.expectedVersion()).isEqualTo(3);
        assertThat(request.branches().getFirst().active()).isFalse();
        assertThat(request.banners().getFirst().imageId()).isEqualTo(image);
        assertThat(request.banners().getFirst().startsAt()).isEqualTo(Instant.parse("2026-12-20T00:00:00Z"));
        assertThat(request.featuredProductIds()).containsExactly(product);
    }

    @Test
    void reportsMissingUnknownAndWronglyTypedProperties() {
        InvalidStoreSettingsException failure = catchThrowableOfType(InvalidStoreSettingsException.class,
                () -> reader.read(bytes("""
                        {"expectedVersion":-1,"store":{"name":1,"hotline":null},"branches":[{"name":"B"}],
                         "banners":[{"imageId":"nope","title":"T","subtitle":null,"linkPath":null,"active":"yes",
                           "startsAt":"tomorrow","endsAt":null}],
                         "featuredProductIds":[1],"surprise":true}
                        """)));

        assertThat(failure.getFieldErrors()).containsOnlyKeys("surprise");
    }

    @Test
    void reportsNestedErrorsOnceTheTopLevelShapeIsRight() {
        InvalidStoreSettingsException failure = catchThrowableOfType(InvalidStoreSettingsException.class,
                () -> reader.read(bytes("""
                        {"expectedVersion":-1,"store":{"name":1,"hotline":null},"branches":[{"name":"B"}],
                         "banners":[{"imageId":"nope","title":"T","subtitle":null,"linkPath":null,"active":"yes",
                           "startsAt":"tomorrow","endsAt":null}],
                         "featuredProductIds":[1]}
                        """)));

        assertThat(failure.getFieldErrors()).containsOnlyKeys("expectedVersion", "store.email",
                "branches[0].address", "branches[0].phone", "branches[0].openingHours", "branches[0].active",
                "banners[0].imageId", "banners[0].active", "banners[0].startsAt", "featuredProductIds[0]");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "[]", "{", "{\"a\":1}{}", "{\"expectedVersion\":0,\"expectedVersion\":1}"})
    void rejectsBodiesThatAreNotOneJsonObject(String body) {
        InvalidStoreSettingsException failure = catchThrowableOfType(InvalidStoreSettingsException.class,
                () -> reader.read(bytes(body)));

        assertThat(failure.getStatus()).isEqualTo(400);
    }

    @Test
    void limitsListSizes() {
        String branches = ("{\"name\":\"B\",\"address\":\"A\",\"phone\":null,\"openingHours\":null,\"active\":true},")
                .repeat(21);
        InvalidStoreSettingsException failure = catchThrowableOfType(InvalidStoreSettingsException.class,
                () -> reader.read(bytes("""
                        {"expectedVersion":0,"store":{"name":"S","hotline":null,"email":null},
                         "branches":[%s],"banners":[],"featuredProductIds":[]}
                        """.formatted(branches.substring(0, branches.length() - 1)))));

        assertThat(failure.getFieldErrors()).containsOnlyKeys("branches");
    }

    @Test
    void readsOptionalShippingFeeAndPaymentMethods() {
        StoreSettingsRequest request = reader.read(bytes("""
                {"expectedVersion":1,"store":{"name":"Store","hotline":null,"email":null},
                 "branches":[],"banners":[],"featuredProductIds":[],
                 "shippingFee":45000,
                 "paymentMethods":[{"code":"COD","enabled":true},{"code":"VNPAY","enabled":false}]}
                """));

        assertThat(request.shippingFee()).isEqualTo(45_000L);
        assertThat(request.paymentMethods()).containsExactly(
                new StoreSettingsRequest.PaymentMethodToggle("COD", true),
                new StoreSettingsRequest.PaymentMethodToggle("VNPAY", false));
    }

    private static byte[] bytes(String json) {
        return json.getBytes(StandardCharsets.UTF_8);
    }
}

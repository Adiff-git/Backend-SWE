package com.example.demo.store.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Full replacement of the store configuration (PUT). Every property is required in the JSON body;
 * optional values are explicit nulls and empty lists are {@code []}. Text is trimmed and checked by
 * the domain validator.
 */
public record StoreSettingsRequest(
        @PositiveOrZero long expectedVersion,
        @NotNull @Valid Profile store,
        @NotNull @Size(max = 20) List<@NotNull @Valid Branch> branches,
        @NotNull @Size(max = 10) List<@NotNull @Valid Banner> banners,
        @NotNull @Size(max = 12) List<@NotNull UUID> featuredProductIds,
        Long shippingFee,
        @Size(max = 20) List<@NotNull @Valid PaymentMethodToggle> paymentMethods) {

    public StoreSettingsRequest(long expectedVersion, Profile store, List<Branch> branches, List<Banner> banners,
            List<UUID> featuredProductIds) {
        this(expectedVersion, store, branches, banners, featuredProductIds, null, null);
    }

    public record Profile(@NotNull String name, String hotline, String email) {}

    public record Branch(@NotNull String name, @NotNull String address, String phone, String openingHours,
            @NotNull Boolean active) {}

    public record Banner(@NotNull UUID imageId, @NotNull String title, String subtitle, String linkPath,
            @NotNull Boolean active, Instant startsAt, Instant endsAt) {}

    public record PaymentMethodToggle(@NotNull String code, @NotNull Boolean enabled) {}
}

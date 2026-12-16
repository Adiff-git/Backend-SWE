package com.example.demo.store.dto.response;

import com.example.demo.catalog.dto.response.ProductListingItem;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** Admin and storefront views of the store configuration. */
public final class StoreSettingsResponse {
    private StoreSettingsResponse() {}

    public record Profile(String name, String hotline, String email) {}

    public record Branch(String name, String address, String phone, String openingHours, boolean active) {}

    /** {@code imageUrl} is a temporary signed URL, null when it cannot be signed now. */
    public record AdminBanner(UUID imageId, String imageUrl, String title, String subtitle, String linkPath,
            boolean active, Instant startsAt, Instant endsAt) {}

    @Schema(name = "StoreConfiguredPaymentMethod")
    public record PaymentMethod(String code, String name, boolean enabled, boolean integrationAvailable) {}

    public record Admin(long version, Instant updatedAt, Long updatedBy, Profile store, List<Branch> branches,
            List<AdminBanner> banners, List<UUID> featuredProductIds, List<ProductListingItem> featuredProducts,
            long shippingFee, List<PaymentMethod> paymentMethods) {}

    public record PublicBranch(String name, String address, String phone, String openingHours) {}

    public record Storefront(Profile store, List<PublicBranch> branches, long shippingFee) {}

    public record PublicBanner(String imageUrl, String title, String subtitle, String linkPath) {}

    public record Homepage(List<PublicBanner> banners, List<ProductListingItem> featuredProducts) {}

    public record Revision(long version, long actorUserId, Instant changedAt, JsonNode snapshot) {}

    public record RevisionPage(List<Revision> items, int page, int size, long totalElements, long totalPages) {}
}

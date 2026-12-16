package com.example.demo.store.converter;

import com.example.demo.catalog.dto.response.ProductListingItem;
import com.example.demo.store.dto.request.StoreSettingsRequest;
import com.example.demo.store.dto.response.StoreSettingsResponse;
import com.example.demo.store.dto.response.StoreSettingsResponse.AdminBanner;
import com.example.demo.store.dto.response.StoreSettingsResponse.Branch;
import com.example.demo.store.dto.response.StoreSettingsResponse.Profile;
import com.example.demo.store.entity.HomepageBanner;
import com.example.demo.store.entity.HomepageFeaturedProduct;
import com.example.demo.store.entity.StoreBranch;
import com.example.demo.store.entity.StoreSettings;
import com.example.demo.store.entity.StoreSettingsRevision;
import com.example.demo.store.service.StorePaymentMethodPort;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Maps store settings rows to response DTOs and revision snapshots; no data access. */
@Component
@RequiredArgsConstructor
public class StoreSettingsConverter {
    private final JsonMapper json;

    public List<StoreBranch> toBranches(List<StoreSettingsRequest.Branch> branches) {
        List<StoreBranch> rows = new ArrayList<>(branches.size());
        for (int i = 0; i < branches.size(); i++) {
            StoreSettingsRequest.Branch b = branches.get(i);
            rows.add(new StoreBranch(i, b.name(), b.address(), b.phone(), b.openingHours(), b.active()));
        }
        return rows;
    }

    public List<HomepageBanner> toBanners(List<StoreSettingsRequest.Banner> banners) {
        List<HomepageBanner> rows = new ArrayList<>(banners.size());
        for (int i = 0; i < banners.size(); i++) {
            StoreSettingsRequest.Banner b = banners.get(i);
            rows.add(new HomepageBanner(i, b.imageId(), b.title(), b.subtitle(), b.linkPath(), b.active(),
                    b.startsAt(), b.endsAt()));
        }
        return rows;
    }

    public List<HomepageFeaturedProduct> toFeatured(List<UUID> productIds) {
        List<HomepageFeaturedProduct> rows = new ArrayList<>(productIds.size());
        for (int i = 0; i < productIds.size(); i++) rows.add(new HomepageFeaturedProduct(i, productIds.get(i)));
        return rows;
    }

    public StoreSettingsResponse.Admin toAdmin(StoreSettings settings, List<StoreBranch> branches,
            List<HomepageBanner> banners, List<HomepageFeaturedProduct> featured, Map<UUID, String> imageUrls,
            List<ProductListingItem> featuredProducts, List<StorePaymentMethodPort.ConfiguredPaymentMethod> paymentMethods) {
        return new StoreSettingsResponse.Admin(settings.getVersion(), settings.getUpdatedAt(), settings.getUpdatedBy(),
                profile(settings),
                branches.stream().map(b -> new Branch(b.getName(), b.getAddress(), b.getPhone(), b.getOpeningHours(),
                        b.isActive())).toList(),
                banners.stream().map(b -> new AdminBanner(b.getImageId(), imageUrls.get(b.getImageId()), b.getTitle(),
                        b.getSubtitle(), b.getLinkPath(), b.isActive(), b.getStartsAt(), b.getEndsAt())).toList(),
                featured.stream().map(HomepageFeaturedProduct::getProductId).toList(),
                featuredProducts,
                settings.getShippingFee(),
                paymentMethods.stream()
                        .map(pm -> new StoreSettingsResponse.PaymentMethod(pm.code(), pm.name(), pm.enabled(), pm.integrationAvailable()))
                        .toList());
    }

    public StoreSettingsResponse.Storefront toStorefront(StoreSettings settings, List<StoreBranch> branches) {
        return new StoreSettingsResponse.Storefront(profile(settings), branches.stream().filter(StoreBranch::isActive)
                .map(b -> new StoreSettingsResponse.PublicBranch(b.getName(), b.getAddress(), b.getPhone(),
                        b.getOpeningHours()))
                .toList(), settings.getShippingFee());
    }

    /** Visible banners only; a banner whose image URL is unavailable is left out. */
    public StoreSettingsResponse.Homepage toHomepage(List<HomepageBanner> visibleBanners, Map<UUID, String> imageUrls,
            List<ProductListingItem> featuredProducts) {
        return new StoreSettingsResponse.Homepage(visibleBanners.stream()
                .filter(b -> imageUrls.get(b.getImageId()) != null)
                .map(b -> new StoreSettingsResponse.PublicBanner(imageUrls.get(b.getImageId()), b.getTitle(),
                        b.getSubtitle(), b.getLinkPath()))
                .toList(), featuredProducts);
    }

    public StoreSettingsResponse.RevisionPage toRevisionPage(Page<StoreSettingsRevision> page) {
        return new StoreSettingsResponse.RevisionPage(page.getContent().stream()
                .map(r -> new StoreSettingsResponse.Revision(r.getVersion(), r.getActorUserId(), r.getChangedAt(),
                        json.readTree(r.getSnapshot())))
                .toList(), page.getNumber(), page.getSize(), page.getTotalElements(), page.getTotalPages());
    }

    /** JSON snapshot of a saved configuration for the revision log. */
    public String toSnapshot(StoreSettings saved, StoreSettingsRequest request,
            List<StorePaymentMethodPort.ConfiguredPaymentMethod> paymentMethods) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("version", saved.getVersion());
        snapshot.put("store", profile(saved));
        snapshot.put("shippingFee", saved.getShippingFee());
        snapshot.put("paymentMethods", paymentMethods);
        snapshot.put("branches", request.branches());
        snapshot.put("banners", request.banners());
        snapshot.put("featuredProductIds", request.featuredProductIds());
        return json.writeValueAsString(snapshot);
    }

    private static Profile profile(StoreSettings settings) {
        return new Profile(settings.getStoreName(), settings.getHotline(), settings.getSupportEmail());
    }
}

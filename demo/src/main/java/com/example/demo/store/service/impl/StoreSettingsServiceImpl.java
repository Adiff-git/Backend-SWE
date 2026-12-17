package com.example.demo.store.service.impl;

import com.example.demo.catalog.dto.response.ProductListingItem;
import com.example.demo.catalog.exception.ProductNotFoundException;
import com.example.demo.catalog.service.ProductCatalogService;
import com.example.demo.media.dto.response.ImageAccessResponse;
import com.example.demo.media.exception.ImageUploadNotFoundException;
import com.example.demo.media.exception.InvalidImageRequestException;
import com.example.demo.media.exception.UploadStateConflictException;
import com.example.demo.media.service.MediaService;
import com.example.demo.recommendation.RecommendationHydrator;
import com.example.demo.store.converter.StoreSettingsConverter;
import com.example.demo.store.dto.request.StoreSettingsRequest;
import com.example.demo.store.dto.response.StoreSettingsResponse;
import com.example.demo.store.entity.HomepageBanner;
import com.example.demo.store.entity.HomepageFeaturedProduct;
import com.example.demo.store.entity.StoreBranch;
import com.example.demo.store.entity.StoreSettings;
import com.example.demo.store.entity.StoreSettingsRevision;
import com.example.demo.store.exception.InvalidStoreSettingsException;
import com.example.demo.store.exception.StoreSettingsConflictException;
import com.example.demo.store.exception.StoreSettingsReferenceException;
import com.example.demo.store.repository.HomepageBannerRepository;
import com.example.demo.store.repository.HomepageFeaturedProductRepository;
import com.example.demo.store.repository.StoreBranchRepository;
import com.example.demo.store.repository.StoreSettingsRepository;
import com.example.demo.store.repository.StoreSettingsRevisionRepository;
import com.example.demo.store.service.StorePaymentMethodPort;
import com.example.demo.store.service.StoreSettingsService;
import com.example.demo.store.validator.StoreSettingsValidator;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Store settings workflows. Product cards come from {@link RecommendationHydrator}, which runs in
 * its own transaction after the settings rows are read, so a hydration failure cannot roll back or
 * fail the settings read.
 */
@Service
@RequiredArgsConstructor
public class StoreSettingsServiceImpl implements StoreSettingsService {
    private static final Logger log = LoggerFactory.getLogger(StoreSettingsServiceImpl.class);
    private static final int MAX_FEATURED = 12;

    private final StoreSettingsRepository settings;
    private final StoreBranchRepository branches;
    private final HomepageBannerRepository banners;
    private final HomepageFeaturedProductRepository featured;
    private final StoreSettingsRevisionRepository revisions;
    private final StoreSettingsValidator validator;
    private final StoreSettingsConverter converter;
    private final Validator beanValidator;
    private final ProductCatalogService catalog;
    private final MediaService media;
    private final RecommendationHydrator hydrator;
    private final StorePaymentMethodPort paymentMethods;
    private final TransactionTemplate transactions;
    private final Clock clock;

    @Override
    public StoreSettingsResponse.Admin getAdminSettings() {
        Snapshot saved = load();
        return converter.toAdmin(saved.settings(), saved.branches(), saved.banners(), saved.featured(),
                imageUrls(saved.banners()), products(saved.featured()), saved.paymentMethods());
    }

    /**
     * Not transactional as a whole: Media verifies new banner objects in storage before the
     * database transaction, so no row lock is held during that call.
     */
    @Override
    public StoreSettingsResponse.Admin replaceSettings(long actorUserId, StoreSettingsRequest raw) {
        StoreSettingsRequest request = validator.normalize(checkShape(raw));
        Set<UUID> keptImages = transactions.execute(status -> {
            if (current().getVersion() != request.expectedVersion()) throw new StoreSettingsConflictException();
            return banners.findAllByOrderByDisplayOrderAsc().stream().map(HomepageBanner::getImageId)
                    .collect(Collectors.toSet());
        });
        checkReferences(actorUserId, request, keptImages);

        transactions.executeWithoutResult(status -> {
            settings.insertDefaultIfMissing();
            StoreSettings locked = settings.findForUpdate(StoreSettings.SINGLETON_ID).orElseThrow();
            // Equal versions under the lock mean the kept images read above are still current.
            if (locked.getVersion() != request.expectedVersion()) throw new StoreSettingsConflictException();
            Instant now = clock.instant();
            branches.deleteAllInBatch();
            banners.deleteAllInBatch();
            featured.deleteAllInBatch();
            branches.saveAll(converter.toBranches(request.branches()));
            banners.saveAll(converter.toBanners(request.banners()));
            featured.saveAll(converter.toFeatured(request.featuredProductIds()));
            if (request.paymentMethods() != null) {
                Map<String, Boolean> updates = new LinkedHashMap<>();
                for (StoreSettingsRequest.PaymentMethodToggle pm : request.paymentMethods()) {
                    updates.put(pm.code(), pm.enabled());
                }
                List<String> unknown = paymentMethods.updateActiveFlags(updates);
                if (!unknown.isEmpty()) {
                    Map<String, List<String>> errs = new LinkedHashMap<>();
                    for (int i = 0; i < request.paymentMethods().size(); i++) {
                        String code = request.paymentMethods().get(i).code();
                        if (unknown.contains(code)) {
                            errs.put("paymentMethods[" + i + "].code", List.of("is not a configured payment method"));
                        }
                    }
                    throw new StoreSettingsReferenceException(errs);
                }
            }
            List<StorePaymentMethodPort.ConfiguredPaymentMethod> configuredMethods = paymentMethods.listAll();
            if (request.paymentMethods() != null
                    && configuredMethods.stream().noneMatch(pm -> pm.enabled() && pm.integrationAvailable())) {
                throw new InvalidStoreSettingsException(Map.of(
                        "paymentMethods", List.of("at least one operational payment method must remain enabled")));
            }
            locked.apply(request.store().name(), request.store().hotline(), request.store().email(),
                    request.shippingFee(), actorUserId, now);
            revisions.save(new StoreSettingsRevision(locked.getVersion(), actorUserId, now,
                    converter.toSnapshot(locked, request, configuredMethods)));
        });
        log.info("store settings saved actor={} version={}", actorUserId, request.expectedVersion() + 1);
        return getAdminSettings();
    }

    @Override
    @Transactional(readOnly = true)
    public StoreSettingsResponse.RevisionPage listRevisions(int page, int size) {
        Map<String, List<String>> errors = new LinkedHashMap<>();
        if (page < 0) errors.put("page", List.of("must be 0 or greater"));
        if (size < 1 || size > 100) errors.put("size", List.of("must be between 1 and 100"));
        if (!errors.isEmpty()) throw new InvalidStoreSettingsException(errors);
        return converter.toRevisionPage(revisions.findAllByOrderByVersionDesc(PageRequest.of(page, size)));
    }

    @Override
    public StoreSettingsResponse.Storefront getStorefront() {
        Snapshot saved = load();
        return converter.toStorefront(saved.settings(), saved.branches());
    }

    @Override
    public StoreSettingsResponse.Homepage getHomepage() {
        Snapshot saved = load();
        Instant now = clock.instant();
        List<HomepageBanner> visible = saved.banners().stream().filter(banner -> banner.isVisibleAt(now)).toList();
        return converter.toHomepage(visible, imageUrls(visible), products(saved.featured()));
    }

    @Override
    @Transactional(readOnly = true)
    public long getCurrentShippingFee() {
        return settings.findById(StoreSettings.SINGLETON_ID)
                .map(StoreSettings::getShippingFee)
                .orElse(30_000L);
    }

    /** Saved rows read in one short transaction; product cards and image URLs are built afterwards. */
    private Snapshot load() {
        return transactions.execute(status -> new Snapshot(current(), branches.findAllByOrderByDisplayOrderAsc(),
                banners.findAllByOrderByDisplayOrderAsc(), featured.findAllByOrderByDisplayOrderAsc(),
                paymentMethods.listAll()));
    }

    private record Snapshot(StoreSettings settings, List<StoreBranch> branches, List<HomepageBanner> banners,
            List<HomepageFeaturedProduct> featured,
            List<StorePaymentMethodPort.ConfiguredPaymentMethod> paymentMethods) {}

    /** The settings row, restored to version 0 if a test or operator removed it. */
    private StoreSettings current() {
        return settings.findById(StoreSettings.SINGLETON_ID).orElseGet(() -> {
            settings.insertDefaultIfMissing();
            return settings.findById(StoreSettings.SINGLETON_ID).orElseThrow();
        });
    }

    private StoreSettingsRequest checkShape(StoreSettingsRequest request) {
        Set<ConstraintViolation<StoreSettingsRequest>> violations = beanValidator.validate(request);
        if (violations.isEmpty()) return request;
        Map<String, List<String>> errors = new LinkedHashMap<>();
        for (ConstraintViolation<StoreSettingsRequest> violation : violations)
            errors.computeIfAbsent(violation.getPropertyPath().toString(), key -> new ArrayList<>())
                    .add(violation.getMessage());
        throw new InvalidStoreSettingsException(errors);
    }

    /** R1 featured products are published; R2 newly used banner images belong to the actor. */
    private void checkReferences(long actor, StoreSettingsRequest request, Set<UUID> keptImages) {
        Map<String, List<String>> errors = new LinkedHashMap<>();
        for (int i = 0; i < request.featuredProductIds().size(); i++) {
            try {
                catalog.getPublishedProductEntity(request.featuredProductIds().get(i));
            } catch (ProductNotFoundException missing) {
                errors.put("featuredProductIds[" + i + "]", List.of("must be a published product"));
            }
        }
        Map<UUID, Boolean> checked = new HashMap<>();
        for (int i = 0; i < request.banners().size(); i++) {
            UUID image = request.banners().get(i).imageId();
            if (keptImages.contains(image)) continue;
            boolean usable = checked.computeIfAbsent(image, id -> {
                try {
                    media.validateImageForAttachment(actor, id);
                    return true;
                } catch (ImageUploadNotFoundException | UploadStateConflictException | InvalidImageRequestException e) {
                    return false;
                }
            });
            if (!usable) errors.put("banners[" + i + "].imageId", List.of("must be a completed image you uploaded"));
        }
        if (!errors.isEmpty()) throw new StoreSettingsReferenceException(errors);
    }

    private Map<UUID, String> imageUrls(List<HomepageBanner> rows) {
        if (rows.isEmpty()) return Map.of();
        Map<UUID, String> urls = new HashMap<>();
        for (Map.Entry<UUID, ImageAccessResponse> entry
                : media.getSafeAttachedImages(rows.stream().map(HomepageBanner::getImageId).distinct().toList()).entrySet())
            urls.put(entry.getKey(), entry.getValue().getFinalUrl());
        return urls;
    }

    /** Product cards are optional: a hydration problem never fails the settings read. */
    private List<ProductListingItem> products(List<HomepageFeaturedProduct> rows) {
        if (rows.isEmpty()) return List.of();
        try {
            return hydrator.hydrate(rows.stream().map(HomepageFeaturedProduct::getProductId).toList(), MAX_FEATURED);
        } catch (RuntimeException e) {
            log.warn("store featured products unavailable: {}", e.getClass().getSimpleName());
            return List.of();
        }
    }
}

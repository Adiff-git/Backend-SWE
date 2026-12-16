package com.example.demo.store.service;

import com.example.demo.store.dto.request.StoreSettingsRequest;
import com.example.demo.store.dto.response.StoreSettingsResponse;

public interface StoreSettingsService {
    /** Current configuration for administrators, including hidden entries and the version. */
    StoreSettingsResponse.Admin getAdminSettings();

    /** Replaces the whole configuration when {@code expectedVersion} is current. */
    StoreSettingsResponse.Admin replaceSettings(long actorUserId, StoreSettingsRequest request);

    /** Saved revisions, newest first. */
    StoreSettingsResponse.RevisionPage listRevisions(int page, int size);

    /** Public store profile and active branches. */
    StoreSettingsResponse.Storefront getStorefront();

    /** Public homepage: banners visible now and featured products still published. */
    StoreSettingsResponse.Homepage getHomepage();

    /** Current configured flat shipping fee in VND. */
    long getCurrentShippingFee();
}

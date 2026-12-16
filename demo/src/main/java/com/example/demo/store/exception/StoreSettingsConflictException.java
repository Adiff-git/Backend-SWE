package com.example.demo.store.exception;

import java.util.Map;

/** 409: another administrator saved first; reload before saving again. */
public class StoreSettingsConflictException extends StoreSettingsException {
    public StoreSettingsConflictException() {
        super(409, "Store settings were changed by another administrator", "STORE_SETTINGS_STALE", Map.of());
    }
}

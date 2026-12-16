package com.example.demo.store.exception;

import java.util.List;
import java.util.Map;

/** 422: a featured product or banner image cannot be used. */
public class StoreSettingsReferenceException extends StoreSettingsException {
    public StoreSettingsReferenceException(Map<String, List<String>> fieldErrors) {
        super(422, "Store settings reference unusable content", "STORE_SETTINGS_REFERENCE_INVALID", fieldErrors);
    }
}

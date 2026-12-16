package com.example.demo.store.exception;

import java.util.List;
import java.util.Map;

/** 400: the body is malformed or a field breaks a format rule. */
public class InvalidStoreSettingsException extends StoreSettingsException {
    public InvalidStoreSettingsException(Map<String, List<String>> fieldErrors) {
        super(400, "Invalid store settings", "STORE_SETTINGS_INVALID", fieldErrors);
    }
}

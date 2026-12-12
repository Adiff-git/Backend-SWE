package com.example.demo.store.exception;

import java.util.Map;

/** 415: the replacement body must be sent as application/json. */
public class StoreSettingsMediaTypeException extends StoreSettingsException {
    public StoreSettingsMediaTypeException() {
        super(415, "Content-Type must be application/json", "STORE_SETTINGS_MEDIA_TYPE", Map.of());
    }
}

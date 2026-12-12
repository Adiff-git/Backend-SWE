package com.example.demo.store.exception;

import com.example.demo.common.exception.ApplicationException;
import java.util.List;
import java.util.Map;

/** Store settings failure; {@code fieldErrors} lists the JSON locations at fault. */
public class StoreSettingsException extends ApplicationException {
    private final String code;
    private final Map<String, List<String>> fieldErrors;

    protected StoreSettingsException(int status, String detail, String code, Map<String, List<String>> fieldErrors) {
        super(status, detail);
        this.code = code;
        this.fieldErrors = Map.copyOf(fieldErrors);
    }

    @Override
    public String getCode() {
        return code;
    }

    @Override
    public Map<String, Object> getProperties() {
        return fieldErrors.isEmpty() ? Map.of() : Map.of("fieldErrors", fieldErrors);
    }

    public Map<String, List<String>> getFieldErrors() {
        return fieldErrors;
    }
}

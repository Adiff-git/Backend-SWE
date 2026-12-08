package com.example.demo.voucher.exception;

import com.example.demo.common.exception.ApplicationException;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;

public class VoucherCodeRateLimitedException extends ApplicationException {
    private final long retryAfterSeconds;

    public VoucherCodeRateLimitedException(long retryAfterSeconds) {
        super(HttpStatus.TOO_MANY_REQUESTS, "Too many voucher code attempts. Try again later.");
        this.retryAfterSeconds = retryAfterSeconds;
    }

    @Override
    public String getCode() {
        return "VOUCHER_CODE_RATE_LIMITED";
    }

    @Override
    public Map<String, Object> getProperties() {
        return Map.of("retryAfterSeconds", retryAfterSeconds);
    }

    @Override
    public Map<String, String> getHeaders() {
        return Map.of(HttpHeaders.RETRY_AFTER, Long.toString(retryAfterSeconds),
                HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, HttpHeaders.RETRY_AFTER);
    }
}

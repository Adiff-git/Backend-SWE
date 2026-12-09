package com.example.demo.voucher.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.demo.voucher.exception.VoucherCodeRateLimitedException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class VoucherCodeAttemptLimiterTest {
    private final AtomicLong clock = new AtomicLong();

    @Test void acquire_shouldAllowThresholdPerCustomerThenReportRetryAfter() {
        var limiter = new VoucherCodeAttemptLimiter(2, 10, clock::get);
        limiter.acquire(1L);
        limiter.acquire(1L);
        limiter.acquire(2L);
        clock.set(TimeUnit.SECONDS.toNanos(20));
        assertThatThrownBy(() -> limiter.acquire(1L)).isInstanceOfSatisfying(VoucherCodeRateLimitedException.class, failure -> {
            assertThat(failure.getStatus()).isEqualTo(429);
            assertThat(failure.getHeaders()).containsEntry("Retry-After", "40");
        });
    }

    @Test void acquire_shouldResetAfterTheWindow() {
        var limiter = new VoucherCodeAttemptLimiter(1, 10, clock::get);
        limiter.acquire(1L);
        assertThat(limiter.retryAfter(1L)).isPositive();
        clock.set(TimeUnit.MINUTES.toNanos(1));
        assertThat(limiter.retryAfter(1L)).isZero();
    }

    @Test void acquire_shouldRefuseNewCustomersWhenCapacityIsFull() {
        var limiter = new VoucherCodeAttemptLimiter(5, 1, clock::get);
        limiter.acquire(1L);
        assertThat(limiter.retryAfter(2L)).isPositive();
        assertThat(limiter.retryAfter(1L)).isZero();
    }
}

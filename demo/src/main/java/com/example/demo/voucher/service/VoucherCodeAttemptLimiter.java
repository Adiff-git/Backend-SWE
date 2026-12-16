package com.example.demo.voucher.service;

import com.example.demo.voucher.exception.VoucherCodeRateLimitedException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Fixed one-minute window of voucher code attempts per customer, limiting code guessing. State is per instance;
 * each application node enforces its own budget.
 */
@Component
public class VoucherCodeAttemptLimiter {
    private static final long WINDOW_NANOS = TimeUnit.MINUTES.toNanos(1);
    private static final long SECOND_NANOS = TimeUnit.SECONDS.toNanos(1);

    private final Map<Long, Integer> attempts = new HashMap<>();
    private final int threshold;
    private final int capacity;
    private final LongSupplier time;
    private long startedAt;

    @Autowired
    public VoucherCodeAttemptLimiter(@Value("${voucher.code-attempts-per-minute:10}") int threshold,
            @Value("${voucher.code-attempt-customer-capacity:10000}") int capacity) {
        this(threshold, capacity, System::nanoTime);
    }

    VoucherCodeAttemptLimiter(int threshold, int capacity, LongSupplier time) {
        if (threshold < 1 || capacity < 1) throw new IllegalArgumentException("Voucher code attempt limits must be positive");
        this.threshold = threshold;
        this.capacity = capacity;
        this.time = time;
        startedAt = time.getAsLong();
    }

    /** Records one attempt, or throws when the customer has used this window's budget. */
    public void acquire(long customer) {
        long retry = retryAfter(customer);
        if (retry > 0) throw new VoucherCodeRateLimitedException(retry);
    }

    synchronized long retryAfter(long customer) {
        long elapsed = time.getAsLong() - startedAt;
        if (elapsed >= WINDOW_NANOS) {
            startedAt += elapsed;
            elapsed = 0;
            attempts.clear();
        }
        Integer used = attempts.get(customer);
        // When the table is full, new customers are refused for the rest of the window rather than evicting others.
        if (used == null && attempts.size() >= capacity) return Math.max(1, Math.ceilDiv(WINDOW_NANOS - elapsed, SECOND_NANOS));
        int count = used == null ? 0 : used;
        if (count < threshold) {
            attempts.put(customer, count + 1);
            return 0;
        }
        return Math.max(1, Math.ceilDiv(WINDOW_NANOS - elapsed, SECOND_NANOS));
    }
}

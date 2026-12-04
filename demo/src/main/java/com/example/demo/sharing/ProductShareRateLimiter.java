package com.example.demo.sharing;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
class ProductShareRateLimiter {
    private static final long WINDOW_NANOS = TimeUnit.MINUTES.toNanos(1);
    private static final long SECOND_NANOS = TimeUnit.SECONDS.toNanos(1);

    private final Window shares;
    private final Window resolutions;

    @Autowired
    ProductShareRateLimiter(ProductSharingProperties properties) {
        this(properties, System::nanoTime);
    }

    ProductShareRateLimiter(ProductSharingProperties properties, LongSupplier time) {
        shares = new Window(properties.shareRequestsPerMinute(), properties.addressCapacity(), time);
        resolutions = new Window(properties.resolutionsPerMinute(), properties.addressCapacity(), time);
    }

    long shareRetryAfter(String peer) {
        return shares.retryAfter(peer);
    }

    long resolutionRetryAfter(String peer) {
        return resolutions.retryAfter(peer);
    }

    private static final class Window {
        private final Map<String, Integer> attempts = new HashMap<>();
        private final int threshold;
        private final int capacity;
        private final LongSupplier time;
        private long startedAt;
        private int overflow;

        Window(int threshold, int capacity, LongSupplier time) {
            this.threshold = threshold;
            this.capacity = capacity;
            this.time = time;
            startedAt = time.getAsLong();
        }

        // Zero admits the request. Positive values are whole seconds until the window resets.
        synchronized long retryAfter(String peer) {
            long elapsed = time.getAsLong() - startedAt;
            if (elapsed >= WINDOW_NANOS) {
                startedAt += elapsed;
                elapsed = 0;
                attempts.clear();
                overflow = 0;
            }
            if (attempts.containsKey(peer) || attempts.size() < capacity) {
                int used = attempts.getOrDefault(peer, 0);
                if (used < threshold) {
                    attempts.put(peer, used + 1);
                    return 0;
                }
            } else if (overflow < threshold) {
                overflow++;
                return 0;
            }
            return Math.ceilDiv(WINDOW_NANOS - elapsed, SECOND_NANOS);
        }
    }
}

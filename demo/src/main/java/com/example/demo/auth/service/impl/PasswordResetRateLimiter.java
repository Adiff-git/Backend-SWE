package com.example.demo.auth.service.impl;

import com.example.demo.auth.exception.IdentityException;
import java.time.Clock;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Fixed-window limits for the unauthenticated reset endpoints, in memory per node. Requests count whether or not the
 * email exists. Edge limits at the proxy remain the primary defense.
 */
@Component
public class PasswordResetRateLimiter {
    private static final long WINDOW_MILLIS = 60 * 60 * 1000L;
    private static final int MAX_TRACKED = 10_000;
    private final Clock clock;
    private final int perIp;
    private final int perEmail;
    private final Map<String, Window> windows = new ConcurrentHashMap<>();

    private record Window(long start, int count) {}

    public PasswordResetRateLimiter(Clock clock,
            @Value("${security.password-reset.ip-limit-per-hour:30}") int perIp,
            @Value("${security.password-reset.email-limit-per-hour:5}") int perEmail) {
        this.clock = clock;
        this.perIp = perIp;
        this.perEmail = perEmail;
    }

    void checkRequest(String ip, String email) {
        hit("request-ip:" + ip, perIp);
        hit("request-email:" + email, perEmail);
    }

    void checkSubmit(String ip) {
        hit("submit-ip:" + ip, perIp);
    }

    void checkInitialPasswordRequest(String ip, Long owner) {
        hit("initial-request-ip:" + ip, perIp);
        hit("initial-request-owner:" + owner, perEmail);
    }

    void checkInitialPasswordSubmit(String ip) {
        hit("initial-submit-ip:" + ip, perIp);
    }

    private void hit(String key, int limit) {
        if (limit <= 0) return;
        long now = clock.millis();
        if (windows.size() > MAX_TRACKED) windows.entrySet().removeIf(e -> now - e.getValue().start() >= WINDOW_MILLIS);
        Window window = windows.merge(key, new Window(now, 1),
                (old, fresh) -> now - old.start() >= WINDOW_MILLIS ? fresh : new Window(old.start(), old.count() + 1));
        if (window.count() > limit) throw new IdentityException(429, "RATE_LIMITED", "Too many attempts. Try again later");
    }
}

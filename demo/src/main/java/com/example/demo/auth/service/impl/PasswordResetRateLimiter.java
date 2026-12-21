package com.example.demo.auth.service.impl;

import com.example.demo.auth.exception.IdentityException;
import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Per-node fixed-window counters with independent capacity for each key type. */
@Component
public class PasswordResetRateLimiter {
    private static final long WINDOW_MILLIS = Duration.ofHours(1).toMillis();
    private static final int MAX_TRACKED_PER_TYPE = 10_000;
    private final Clock clock;
    private final int perIp;
    private final int perEmail;
    private final LinkedHashMap<String, Window> requestIps = new LinkedHashMap<>();
    private final LinkedHashMap<String, Window> requestEmails = new LinkedHashMap<>();
    private final LinkedHashMap<String, Window> submitIps = new LinkedHashMap<>();
    private final LinkedHashMap<String, Window> initialRequestIps = new LinkedHashMap<>();
    private final LinkedHashMap<String, Window> initialRequestOwners = new LinkedHashMap<>();
    private final LinkedHashMap<String, Window> initialSubmitIps = new LinkedHashMap<>();

    private record Window(long startedAt, int count) {}

    public PasswordResetRateLimiter(Clock clock,
            @Value("${security.password-reset.ip-limit-per-hour:30}") int perIp,
            @Value("${security.password-reset.email-limit-per-hour:5}") int perEmail) {
        this.clock = clock;
        this.perIp = perIp;
        this.perEmail = perEmail;
    }

    synchronized void checkRequest(String ip, String email) {
        long now = clock.millis();
        hit(requestIps, ip, perIp, now);
        hit(requestEmails, email, perEmail, now);
    }

    synchronized void checkSubmit(String ip) {
        hit(submitIps, ip, perIp, clock.millis());
    }

    synchronized void checkInitialPasswordRequest(String ip, Long owner) {
        long now = clock.millis();
        hit(initialRequestIps, ip, perIp, now);
        hit(initialRequestOwners, String.valueOf(owner), perEmail, now);
    }

    synchronized void checkInitialPasswordSubmit(String ip) {
        hit(initialSubmitIps, ip, perIp, clock.millis());
    }

    private static void hit(LinkedHashMap<String, Window> windows, String key, int limit, long now) {
        if (limit <= 0) return;
        while (!windows.isEmpty() && now - windows.firstEntry().getValue().startedAt() >= WINDOW_MILLIS) {
            windows.pollFirstEntry();
        }
        Window current = windows.get(key);
        if (current == null) {
            if (windows.size() >= MAX_TRACKED_PER_TYPE) throw rateLimited();
            windows.put(key, new Window(now, 1));
        } else {
            if (current.count() >= limit) throw rateLimited();
            windows.put(key, new Window(current.startedAt(), current.count() + 1));
        }
    }

    private static IdentityException rateLimited() {
        return new IdentityException(429, "RATE_LIMITED", "Too many attempts. Try again later");
    }
}

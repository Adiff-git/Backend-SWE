package com.example.demo.checkout.payment.controller;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Caps unauthenticated payment callbacks per client address. The window is fixed and in memory, so it bounds a flood
 * on one node without any shared state. Edge limits at the proxy remain the primary defense.
 */
@Component
public class CallbackRateLimitFilter extends OncePerRequestFilter {
    private static final long WINDOW_MILLIS = 60_000;
    private static final int MAX_TRACKED = 10_000;
    private final Clock clock;
    private final int limit;
    private final Map<String, Window> windows = new ConcurrentHashMap<>();

    private record Window(long start, int count) { }

    public CallbackRateLimitFilter(Clock clock, @Value("${checkout.payment.callback-rate-limit:600}") int limit) {
        this.clock = clock;
        this.limit = limit;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return limit <= 0 || !request.getRequestURI().startsWith("/api/payments/vnpay/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        long now = clock.millis();
        if (windows.size() > MAX_TRACKED) windows.entrySet().removeIf(entry -> now - entry.getValue().start() >= WINDOW_MILLIS);
        Window window = windows.merge(request.getRemoteAddr(), new Window(now, 1),
                (old, fresh) -> now - old.start() >= WINDOW_MILLIS ? fresh : new Window(old.start(), old.count() + 1));
        if (window.count() > limit) {
            response.setStatus(429);
            response.setHeader("Retry-After", Long.toString(Math.max(1, (WINDOW_MILLIS - (now - window.start()) + 999) / 1000)));
            response.setHeader("Cache-Control", "no-store");
            return;
        }
        chain.doFilter(request, response);
    }
}

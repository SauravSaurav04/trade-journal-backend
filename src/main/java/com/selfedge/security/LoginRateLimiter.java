package com.selfedge.security;

import com.selfedge.exception.RateLimitExceededException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

@Component
public class LoginRateLimiter {

    private static final int CLEANUP_THRESHOLD = 1000;

    private final boolean enabled;
    private final int maxAttempts;
    private final long windowSeconds;
    private final ConcurrentHashMap<String, AttemptWindow> windows = new ConcurrentHashMap<>();

    public LoginRateLimiter(
            @Value("${app.auth.rate-limit.enabled:true}") boolean enabled,
            @Value("${app.auth.rate-limit.login-max-attempts:10}") int maxAttempts,
            @Value("${app.auth.rate-limit.window-seconds:60}") long windowSeconds
    ) {
        this.enabled = enabled;
        this.maxAttempts = Math.max(1, maxAttempts);
        this.windowSeconds = Math.max(1L, windowSeconds);
    }

    public void checkAllowed(String key) {
        if (!enabled || key == null || key.isBlank()) {
            return;
        }
        Instant now = Instant.now();
        AttemptWindow window = windows.get(key);
        if (window == null) {
            return;
        }
        if (window.isExpired(now)) {
            windows.remove(key, window);
            return;
        }
        if (window.attempts.get() >= maxAttempts) {
            long retryAfter = Math.max(1L, window.expiresAt.getEpochSecond() - now.getEpochSecond());
            throw new RateLimitExceededException(retryAfter);
        }
    }

    public void recordFailure(String key) {
        if (!enabled || key == null || key.isBlank()) {
            return;
        }
        Instant now = Instant.now();
        if (windows.size() > CLEANUP_THRESHOLD) {
            evictExpired(now);
        }
        windows.compute(key, (k, existing) -> {
            if (existing == null || existing.isExpired(now)) {
                AttemptWindow fresh = new AttemptWindow(now.plusSeconds(windowSeconds));
                fresh.attempts.incrementAndGet();
                return fresh;
            }
            existing.attempts.incrementAndGet();
            return existing;
        });
    }

    public void reset(String key) {
        if (key != null) {
            windows.remove(key);
        }
    }

    private void evictExpired(Instant now) {
        windows.entrySet().removeIf(entry -> entry.getValue().isExpired(now));
    }

    private static final class AttemptWindow {
        private final Instant expiresAt;
        private final AtomicInteger attempts = new AtomicInteger(0);

        private AttemptWindow(Instant expiresAt) {
            this.expiresAt = expiresAt;
        }

        private boolean isExpired(Instant now) {
            return !expiresAt.isAfter(now);
        }
    }
}

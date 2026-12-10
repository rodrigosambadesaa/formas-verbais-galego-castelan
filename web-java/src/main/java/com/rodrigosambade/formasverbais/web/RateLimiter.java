package com.rodrigosambade.formasverbais.web;

import java.time.Clock;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Thread-safe bounded-memory per-IP fixed-window rate limiter (OWASP A04 Insecure Design / DoS protection).
 */
public final class RateLimiter {

    private static final int MAX_TRACKED_CLIENTS = 10_000;

    private final int maxRequestsPerWindow;
    private final long windowMillis;
    private final Clock clock;
    private final ConcurrentHashMap<String, WindowCounter> buckets = new ConcurrentHashMap<>();

    public RateLimiter(int maxRequestsPerWindow, long windowMillis) {
        this(maxRequestsPerWindow, windowMillis, Clock.systemUTC());
    }

    public RateLimiter(int maxRequestsPerWindow, long windowMillis, Clock clock) {
        if (maxRequestsPerWindow <= 0 || windowMillis <= 0) {
            throw new IllegalArgumentException("Rate limiter thresholds must be positive");
        }
        this.maxRequestsPerWindow = maxRequestsPerWindow;
        this.windowMillis = windowMillis;
        this.clock = clock;
    }

    public Decision allow(String clientKey) {
        long now = clock.millis();
        if (buckets.size() >= MAX_TRACKED_CLIENTS) {
            evictExpired(now);
            if (buckets.size() >= MAX_TRACKED_CLIENTS && !buckets.containsKey(clientKey)) {
                return new Decision(false, Math.max(1L, windowMillis / 1000L));
            }
        }

        WindowCounter counter = buckets.computeIfAbsent(clientKey, k -> new WindowCounter(now));
        synchronized (counter) {
            if (now - counter.windowStartMillis >= windowMillis) {
                counter.windowStartMillis = now;
                counter.count = 0;
            }
            counter.count++;
            if (counter.count > maxRequestsPerWindow) {
                long remainingMillis = Math.max(1000L, (counter.windowStartMillis + windowMillis) - now);
                long retryAfterSeconds = (remainingMillis + 999L) / 1000L;
                return new Decision(false, retryAfterSeconds);
            }
            return new Decision(true, 0L);
        }
    }

    private void evictExpired(long now) {
        Iterator<Map.Entry<String, WindowCounter>> it = buckets.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, WindowCounter> entry = it.next();
            WindowCounter c = entry.getValue();
            synchronized (c) {
                if (now - c.windowStartMillis >= windowMillis) {
                    it.remove();
                }
            }
        }
    }

    public record Decision(boolean allowed, long retryAfterSeconds) {
    }

    private static final class WindowCounter {
        long windowStartMillis;
        int count;

        WindowCounter(long windowStartMillis) {
            this.windowStartMillis = windowStartMillis;
            this.count = 0;
        }
    }
}

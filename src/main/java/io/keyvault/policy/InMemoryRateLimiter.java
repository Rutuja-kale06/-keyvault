package io.keyvault.policy;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.keyvault.policy.RateLimiter.Decision;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Sliding-window rate limiter keyed by virtual token. This in-process implementation keeps
 * the demo dependency-free; swap in a Redis-backed limiter for multi-instance deployments
 * (the {@link RateLimiter} contract is the seam).
 */
@Component
public class InMemoryRateLimiter implements RateLimiter {

    private static final long WINDOW_MILLIS = 60_000;

    private final Cache<String, Deque<Long>> windows = Caffeine.newBuilder()
            .expireAfterAccess(Duration.ofMinutes(3))
            .maximumSize(100_000)
            .build();

    @Override
    public Decision check(String key, int limitPerMinute) {
        if (limitPerMinute <= 0) {
            return new Decision(true, Integer.MAX_VALUE, 0, 0);
        }
        Deque<Long> window = windows.get(key, k -> new ArrayDeque<>());
        long now = System.currentTimeMillis();
        synchronized (window) {
            long cutoff = now - WINDOW_MILLIS;
            while (!window.isEmpty() && window.peekFirst() <= cutoff) {
                window.pollFirst();
            }
            if (window.size() >= limitPerMinute) {
                long oldest = window.peekFirst() == null ? now : window.peekFirst();
                long retryAfter = Math.max(1, ((oldest + WINDOW_MILLIS) - now) / 1000);
                return new Decision(false, 0, retryAfter, window.size());
            }
            window.addLast(now);
            return new Decision(true, Math.max(0, limitPerMinute - window.size()), 0, window.size());
        }
    }

    @Override
    public String backend() {
        return "in-memory-sliding-window";
    }
}

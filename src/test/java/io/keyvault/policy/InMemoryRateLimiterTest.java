package io.keyvault.policy;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InMemoryRateLimiterTest {

    @Test
    void enforcesSlidingWindowLimit() {
        InMemoryRateLimiter limiter = new InMemoryRateLimiter();
        String key = "token-a";

        RateLimiter.Decision first = limiter.check(key, 2);
        RateLimiter.Decision second = limiter.check(key, 2);
        RateLimiter.Decision third = limiter.check(key, 2);

        assertTrue(first.allowed());
        assertEquals(1, first.remaining());
        assertTrue(second.allowed());
        assertEquals(0, second.remaining());
        assertFalse(third.allowed());
        assertEquals(0, third.remaining());
        assertTrue(third.retryAfterSeconds() >= 1);
    }

    @Test
    void isolatesKeysFromEachOther() {
        InMemoryRateLimiter limiter = new InMemoryRateLimiter();
        assertTrue(limiter.check("token-a", 1).allowed());
        assertTrue(limiter.check("token-b", 1).allowed());
        assertFalse(limiter.check("token-a", 1).allowed());
    }

    @Test
    void treatsNonPositiveLimitAsUnlimited() {
        InMemoryRateLimiter limiter = new InMemoryRateLimiter();
        for (int i = 0; i < 25; i++) {
            assertTrue(limiter.check("unlimited", 0).allowed());
        }
    }

    @Test
    void exposesBackendName() {
        assertEquals("in-memory-sliding-window", new InMemoryRateLimiter().backend());
    }
}

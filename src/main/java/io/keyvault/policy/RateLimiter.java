package io.keyvault.policy;

public interface RateLimiter {

    Decision check(String key, int limitPerMinute);

    String backend();

    record Decision(boolean allowed, int remaining, long retryAfterSeconds, long used) {
    }
}

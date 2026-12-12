package io.keyvault.policy;

import io.keyvault.policy.RateLimiter.Decision;

public record PolicyEvaluation(
        boolean allowed,
        String code,
        String message,
        int httpStatus,
        Decision rate
) {
    public static PolicyEvaluation allow(Decision rate) {
        return new PolicyEvaluation(true, null, null, 200, rate);
    }

    public static PolicyEvaluation deny(int status, String code, String message, Decision rate) {
        return new PolicyEvaluation(false, code, message, status, rate);
    }
}

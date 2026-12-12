package io.keyvault.common;

import java.time.Instant;
import java.util.List;

public record ApiError(
        String error,
        String message,
        String requestId,
        List<String> details,
        Instant timestamp
) {
    public static ApiError of(String error, String message, String requestId) {
        return new ApiError(error, message, requestId, List.of(), Instant.now());
    }
}

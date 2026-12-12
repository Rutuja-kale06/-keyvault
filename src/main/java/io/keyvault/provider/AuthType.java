package io.keyvault.provider;

/**
 * How a provider credential is attached to an outbound request.
 * <ul>
 *   <li>BEARER - {@code Authorization: Bearer <secret>} (optional prefix override)</li>
 *   <li>HEADER - arbitrary header name, e.g. {@code x-api-key}</li>
 *   <li>QUERY  - query parameter, for legacy APIs</li>
 * </ul>
 */
public enum AuthType {
    BEARER,
    HEADER,
    QUERY;

    public static AuthType normalize(String value) {
        if (value == null || value.isBlank()) {
            return BEARER;
        }
        return AuthType.valueOf(value.trim().toUpperCase());
    }
}

package io.keyvault.token;

import io.keyvault.common.ApiException;

public record IssuedToken(String rawToken, VirtualToken token) {

    public IssuedToken {
        if (rawToken == null || !rawToken.startsWith("kv_")) {
            throw ApiException.badRequest("invalid_token", "Token format is invalid");
        }
    }
}

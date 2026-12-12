package io.keyvault.token;

import io.keyvault.identity.AppUser;
import io.keyvault.identity.Department;

/**
 * Verified caller identity for a gateway request. Derived exclusively from the opaque
 * virtual token; never from client supplied headers.
 */
public record TokenPrincipal(VirtualToken token, AppUser user, Department department) {

    public static TokenPrincipal of(VirtualToken token) {
        return new TokenPrincipal(token, token.getUser(), token.getUser().getDepartment());
    }
}

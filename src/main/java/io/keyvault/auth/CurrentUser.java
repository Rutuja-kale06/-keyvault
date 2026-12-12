package io.keyvault.auth;

import io.keyvault.common.ApiError;
import io.keyvault.identity.AppUser;
import io.keyvault.identity.AppUserRepository;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

@Component
public class CurrentUser {

    private final AppUserRepository userRepository;

    public CurrentUser(AppUserRepository userRepository) {
        this.userRepository = userRepository;
    }

    public AppUser require(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()) {
            throw io.keyvault.common.ApiException.unauthorized("Authentication required");
        }
        return userRepository.findByEmailIgnoreCase(authentication.getName())
                .orElseThrow(() -> io.keyvault.common.ApiException.unauthorized("Unknown session"));
    }
}

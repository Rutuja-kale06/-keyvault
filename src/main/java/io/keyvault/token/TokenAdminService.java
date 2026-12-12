package io.keyvault.token;

import io.keyvault.audit.AuditService;
import io.keyvault.common.ApiException;
import io.keyvault.identity.AppUser;
import io.keyvault.identity.AppUserRepository;
import io.keyvault.identity.UserStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Service
public class TokenAdminService {

    private final TokenService tokenService;
    private final TokenViews tokenViews;
    private final VirtualTokenRepository tokenRepository;
    private final AppUserRepository userRepository;
    private final AuditService auditService;

    public TokenAdminService(TokenService tokenService, TokenViews tokenViews,
                             VirtualTokenRepository tokenRepository, AppUserRepository userRepository,
                             AuditService auditService) {
        this.tokenService = tokenService;
        this.tokenViews = tokenViews;
        this.tokenRepository = tokenRepository;
        this.userRepository = userRepository;
        this.auditService = auditService;
    }

    @Transactional
    public CreatedToken createForEmployee(UUID ownerId, TokenInput input, AppUser actor) {
        AppUser owner = userRepository.findById(ownerId)
                .orElseThrow(() -> ApiException.notFound("Employee not found"));
        if (owner.getStatus() == UserStatus.OFFBOARDED) {
            throw ApiException.conflict("employee_offboarded", "Cannot issue keys to an offboarded employee");
        }
        return createInternal(owner, input);
    }

    @Transactional
    public CreatedToken createForSelf(AppUser owner, TokenInput input) {
        return createInternal(owner, input);
    }

    private CreatedToken createInternal(AppUser owner, TokenInput input) {
        IssuedToken issued = tokenService.create(owner, input.name(), input.allowedModels(),
                input.rateLimitPerMinute(), input.monthlyBudgetUsd(), input.ipAllowlist(), input.expiresAt());
        TokenViews.TokenSummary summary = tokenViews.one(issued.token().getId());
        return new CreatedToken(issued.rawToken(), summary);
    }

    @Transactional
    public void revoke(UUID tokenId, String reason, AppUser actor, boolean enforceOwnership) {
        VirtualToken token = tokenRepository.findById(tokenId)
                .orElseThrow(() -> ApiException.notFound("Virtual key not found"));
        if (enforceOwnership && !token.getUser().getId().equals(actor.getId())) {
            throw ApiException.forbidden("not_owner", "You can only revoke your own virtual keys");
        }
        tokenService.revoke(token, reason, actor);
    }

    @Transactional
    public CreatedToken rotate(UUID tokenId, AppUser actor) {
        VirtualToken token = tokenRepository.findById(tokenId)
                .orElseThrow(() -> ApiException.notFound("Virtual key not found"));
        if (token.isRevoked() || token.isExpired()) {
            throw ApiException.conflict("token_inactive", "Only an active key can be rotated");
        }
        AppUser owner = token.getUser();
        String name = token.getName();
        String allowedModels = token.getAllowedModels();
        int rateLimit = token.getRateLimitPerMin();
        BigDecimal budget = token.getMonthlyBudgetUsd();
        String ipAllowlist = token.getIpAllowlist();
        Instant expiresAt = token.getExpiresAt();

        tokenService.revoke(token, "Rotated - superseded by a new key", actor);
        IssuedToken fresh = tokenService.create(owner, name, allowedModels, rateLimit, budget, ipAllowlist, expiresAt);
        auditService.record(actor.getId(), actor.getEmail(), "TOKEN_ROTATED", "VIRTUAL_TOKEN",
                tokenId.toString(), "old_prefix=" + token.getTokenPrefix()
                        + ", new_prefix=" + fresh.token().getTokenPrefix(), null);
        return new CreatedToken(fresh.rawToken(), tokenViews.one(fresh.token().getId()));
    }

    public record TokenInput(String name, String allowedModels, Integer rateLimitPerMinute,
                             BigDecimal monthlyBudgetUsd, String ipAllowlist, Instant expiresAt) {
    }

    public record CreatedToken(String rawToken, TokenViews.TokenSummary summary) {
    }
}

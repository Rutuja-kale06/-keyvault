package io.keyvault.token;

import io.keyvault.auth.CurrentUser;
import io.keyvault.common.ApiException;
import io.keyvault.identity.AppUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api")
public class TokenController {

    private final TokenAdminService tokenAdminService;
    private final TokenViews tokenViews;
    private final CurrentUser currentUser;

    public TokenController(TokenAdminService tokenAdminService, TokenViews tokenViews, CurrentUser currentUser) {
        this.tokenAdminService = tokenAdminService;
        this.tokenViews = tokenViews;
        this.currentUser = currentUser;
    }

    @GetMapping("/admin/tokens")
    public List<TokenViews.TokenSummary> all() {
        return tokenViews.list(null);
    }

    @GetMapping("/admin/tokens/{id}")
    public TokenViews.TokenSummary one(@PathVariable UUID id) {
        TokenViews.TokenSummary summary = tokenViews.one(id);
        if (summary == null) {
            throw ApiException.notFound("Virtual key not found");
        }
        return summary;
    }

    @PostMapping("/admin/tokens")
    @ResponseStatus(HttpStatus.CREATED)
    public TokenAdminService.CreatedToken create(@Valid @RequestBody AdminCreateTokenRequest request,
                                                 Authentication authentication) {
        AppUser actor = currentUser.require(authentication);
        return tokenAdminService.createForEmployee(request.userId(),
                new TokenAdminService.TokenInput(request.name(), request.allowedModels(),
                        request.rateLimitPerMinute(), request.monthlyBudgetUsd(), request.ipAllowlist(),
                        request.expiresAt()), actor);
    }

    @PostMapping("/admin/tokens/{id}/revoke")
    public TokenViews.TokenSummary revoke(@PathVariable UUID id,
                                          @RequestBody(required = false) RevokeRequest request,
                                          Authentication authentication) {
        AppUser actor = currentUser.require(authentication);
        tokenAdminService.revoke(id, request == null ? null : request.reason(), actor, false);
        return tokenViews.one(id);
    }

    @PostMapping("/admin/tokens/{id}/rotate")
    @ResponseStatus(HttpStatus.CREATED)
    public TokenAdminService.CreatedToken rotate(@PathVariable UUID id, Authentication authentication) {
        AppUser actor = currentUser.require(authentication);
        return tokenAdminService.rotate(id, actor);
    }

    @GetMapping("/me/tokens")
    public List<TokenViews.TokenSummary> mine(Authentication authentication) {
        AppUser me = currentUser.require(authentication);
        return tokenViews.list(me.getId());
    }

    @PostMapping("/me/tokens")
    @ResponseStatus(HttpStatus.CREATED)
    public TokenAdminService.CreatedToken createMine(@Valid @RequestBody CreateTokenRequest request,
                                                     Authentication authentication) {
        AppUser me = currentUser.require(authentication);
        return tokenAdminService.createForSelf(me,
                new TokenAdminService.TokenInput(request.name(), request.allowedModels(),
                        request.rateLimitPerMinute(), request.monthlyBudgetUsd(), request.ipAllowlist(),
                        request.expiresAt()));
    }

    @PostMapping("/me/tokens/{id}/revoke")
    public TokenViews.TokenSummary revokeMine(@PathVariable UUID id,
                                              @RequestBody(required = false) RevokeRequest request,
                                              Authentication authentication) {
        AppUser me = currentUser.require(authentication);
        tokenAdminService.revoke(id, request == null ? null : request.reason(), me, true);
        return tokenViews.one(id);
    }

    public record CreateTokenRequest(
            @NotBlank @Size(max = 120) String name,
            @Size(max = 512) String allowedModels,
            @Min(1) @Max(10_000) Integer rateLimitPerMinute,
            @DecimalMin("0") BigDecimal monthlyBudgetUsd,
            @Size(max = 512) String ipAllowlist,
            Instant expiresAt) {
    }

    public record AdminCreateTokenRequest(
            @NotNull UUID userId,
            @NotBlank @Size(max = 120) String name,
            @Size(max = 512) String allowedModels,
            @Min(1) @Max(10_000) Integer rateLimitPerMinute,
            @DecimalMin("0") BigDecimal monthlyBudgetUsd,
            @Size(max = 512) String ipAllowlist,
            Instant expiresAt) {
    }

    public record RevokeRequest(@Size(max = 240) String reason) {
    }
}

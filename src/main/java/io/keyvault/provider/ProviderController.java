package io.keyvault.provider;

import io.keyvault.auth.CurrentUser;
import io.keyvault.identity.AppUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/admin")
public class ProviderController {

    private final ProviderService providerService;
    private final CurrentUser currentUser;

    public ProviderController(ProviderService providerService, CurrentUser currentUser) {
        this.providerService = providerService;
        this.currentUser = currentUser;
    }

    @GetMapping("/providers")
    public List<ProviderService.ProviderView> providers() {
        return providerService.list();
    }

    @PostMapping("/providers")
    @ResponseStatus(HttpStatus.CREATED)
    public ProviderService.ProviderView create(@Valid @RequestBody CreateProviderBody body,
                                               Authentication authentication) {
        return providerService.create(new ProviderService.CreateProviderRequest(
                body.code(), body.displayName(), body.baseUrl(), body.authType(), body.authHeaderName(),
                body.authQueryParam(), body.authPrefix(), body.enabled()), currentUser.require(authentication));
    }

    @PatchMapping("/providers/{id}/enabled")
    public ProviderService.ProviderView setEnabled(@PathVariable UUID id,
                                                   @RequestBody EnabledBody body,
                                                   Authentication authentication) {
        return providerService.setEnabled(id, body.enabled(), currentUser.require(authentication));
    }

    @PostMapping("/providers/{id}/credentials")
    public ProviderService.ProviderView addCredential(@PathVariable UUID id,
                                                      @Valid @RequestBody CredentialBody body,
                                                      Authentication authentication) {
        return providerService.rotateCredential(id, body.label(), body.secret(),
                currentUser.require(authentication));
    }

    @PostMapping("/providers/{id}/credentials/{credentialId}/disable")
    public ProviderService.ProviderView disableCredential(@PathVariable UUID id,
                                                          @PathVariable UUID credentialId,
                                                          Authentication authentication) {
        return providerService.disableCredential(id, credentialId, currentUser.require(authentication));
    }

    @GetMapping("/models")
    public List<ProviderService.ModelView> models() {
        return providerService.models();
    }

    @PostMapping("/models")
    @ResponseStatus(HttpStatus.CREATED)
    public ProviderService.ModelView createModel(@Valid @RequestBody CreateModelBody body,
                                                 Authentication authentication) {
        return providerService.createModel(new ProviderService.CreateModelRequest(
                body.providerId(), body.name(), body.displayName(), body.inputCostPer1k(),
                body.outputCostPer1k(), body.contextWindow()), currentUser.require(authentication));
    }

    @PatchMapping("/models/{id}/enabled")
    public ProviderService.ModelView setModelEnabled(@PathVariable UUID id,
                                                     @RequestBody EnabledBody body,
                                                     Authentication authentication) {
        AppUser actor = currentUser.require(authentication);
        return providerService.setModelEnabled(id, body.enabled(), actor);
    }

    public record CreateProviderBody(
            @NotBlank @Size(max = 48) String code,
            @NotBlank @Size(max = 120) String displayName,
            @NotBlank @Size(max = 400) String baseUrl,
            String authType,
            @Size(max = 80) String authHeaderName,
            @Size(max = 80) String authQueryParam,
            @Size(max = 40) String authPrefix,
            Boolean enabled) {
    }

    public record EnabledBody(boolean enabled) {
    }

    public record CredentialBody(@Size(max = 120) String label,
                                 @NotBlank @Size(min = 8, max = 4000) String secret) {
    }

    public record CreateModelBody(
            @NotNull UUID providerId,
            @NotBlank @Size(max = 120) String name,
            @Size(max = 160) String displayName,
            @DecimalMin("0") BigDecimal inputCostPer1k,
            @DecimalMin("0") BigDecimal outputCostPer1k,
            Integer contextWindow) {
    }
}

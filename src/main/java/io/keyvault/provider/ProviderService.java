package io.keyvault.provider;

import io.keyvault.audit.AuditService;
import io.keyvault.common.ApiException;
import io.keyvault.credential.CryptoService;
import io.keyvault.credential.SecretStore;
import io.keyvault.identity.AppUser;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
public class ProviderService {

    private final ProviderRepository providerRepository;
    private final ProviderCredentialRepository credentialRepository;
    private final AiModelRepository modelRepository;
    private final SecretStore secretStore;
    private final AuditService auditService;
    private final NamedParameterJdbcTemplate jdbc;

    public ProviderService(ProviderRepository providerRepository,
                           ProviderCredentialRepository credentialRepository,
                           AiModelRepository modelRepository,
                           SecretStore secretStore,
                           AuditService auditService,
                           NamedParameterJdbcTemplate jdbc) {
        this.providerRepository = providerRepository;
        this.credentialRepository = credentialRepository;
        this.modelRepository = modelRepository;
        this.secretStore = secretStore;
        this.auditService = auditService;
        this.jdbc = jdbc;
    }

    public List<ProviderView> list() {
        return providerRepository.findAllByOrderByDisplayNameAsc().stream()
                .map(this::view)
                .toList();
    }

    private ProviderView view(Provider provider) {
        ProviderCredential active = credentialRepository
                .findFirstByProviderIdAndActiveTrueOrderByLastRotatedAtDesc(provider.getId())
                .orElse(null);
        CredentialView credential = active == null ? null : new CredentialView(
                active.getId(), active.getLabel(), active.getLastFour(),
                active.getLastRotatedAt(), active.getKeyVersion());
        return new ProviderView(provider.getId(), provider.getCode(), provider.getDisplayName(),
                provider.getBaseUrl(), provider.getAuthType().name(), provider.getAuthHeaderName(),
                provider.getAuthQueryParam(), provider.getAuthPrefix(), provider.isEnabled(),
                credential, credentialRepository.findAllByProviderIdOrderByCreatedAtDesc(provider.getId()).size(),
                modelRepository.countByProviderId(provider.getId()));
    }

    @Transactional
    public ProviderView create(CreateProviderRequest request, AppUser actor) {
        String code = request.code().trim().toLowerCase(Locale.ROOT);
        if (!code.matches("[a-z0-9][a-z0-9-]{1,47}")) {
            throw ApiException.badRequest("invalid_code",
                    "Provider code must be 2-48 characters of lowercase letters, digits or hyphens");
        }
        if (providerRepository.findByCodeIgnoreCase(code).isPresent()) {
            throw ApiException.conflict("provider_exists", "A provider with that code already exists");
        }
        String baseUrl = request.baseUrl().trim();
        if (!baseUrl.startsWith("http://") && !baseUrl.startsWith("https://")) {
            throw ApiException.badRequest("invalid_base_url", "Base URL must start with http:// or https://");
        }
        Provider provider = new Provider();
        provider.setCode(code);
        provider.setDisplayName(request.displayName().trim());
        provider.setBaseUrl(baseUrl);
        provider.setAuthType(AuthType.normalize(request.authType()));
        provider.setAuthHeaderName(request.authHeaderName());
        provider.setAuthQueryParam(request.authQueryParam());
        provider.setAuthPrefix(request.authPrefix());
        provider.setEnabled(request.enabled() == null || request.enabled());
        provider.setCreatedAt(Instant.now());
        providerRepository.save(provider);
        auditService.record(actor.getId(), actor.getEmail(), "PROVIDER_CREATED", "PROVIDER",
                provider.getId().toString(), "code=" + code, null);
        return view(provider);
    }

    @Transactional
    public ProviderView setEnabled(UUID providerId, boolean enabled, AppUser actor) {
        Provider provider = require(providerId);
        provider.setEnabled(enabled);
        providerRepository.save(provider);
        auditService.record(actor.getId(), actor.getEmail(), "PROVIDER_TOGGLED", "PROVIDER",
                providerId.toString(), "enabled=" + enabled, null);
        return view(provider);
    }

    /**
     * Stores a credential encrypted. Adding a new secret retires the previous one, giving
     * operators an auditable rotation trail without ever exposing plaintext.
     */
    @Transactional
    public ProviderView rotateCredential(UUID providerId, String label, String secret, AppUser actor) {
        Provider provider = require(providerId);
        if (secret == null || secret.trim().length() < 8) {
            throw ApiException.badRequest("invalid_secret", "Secret must be at least 8 characters");
        }
        boolean hasActive = credentialRepository.countByProviderIdAndActiveTrue(providerId) > 0;
        credentialRepository.findAllByProviderIdOrderByCreatedAtDesc(providerId).stream()
                .filter(ProviderCredential::isActive)
                .forEach(existing -> {
                    existing.setActive(false);
                    credentialRepository.save(existing);
                });

        SecretStore.SealedSecret sealed = secretStore.seal(secret.trim());
        ProviderCredential credential = new ProviderCredential();
        credential.setProvider(provider);
        credential.setLabel(label == null || label.isBlank() ? "Primary" : label.trim());
        credential.setCiphertext(sealed.ciphertext());
        credential.setKeyVersion(sealed.keyVersion());
        credential.setLastFour(sealed.lastFour());
        credential.setActive(true);
        credential.setLastRotatedAt(Instant.now());
        credential.setCreatedAt(Instant.now());
        credentialRepository.save(credential);

        auditService.record(actor.getId(), actor.getEmail(),
                hasActive ? "CREDENTIAL_ROTATED" : "CREDENTIAL_ADDED", "PROVIDER", providerId.toString(),
                "label=" + credential.getLabel() + ", fingerprint=" + CryptoService.fingerprint(secret.trim())
                        + ", keyVersion=" + sealed.keyVersion(), null);
        return view(provider);
    }

    @Transactional
    public ProviderView disableCredential(UUID providerId, UUID credentialId, AppUser actor) {
        Provider provider = require(providerId);
        ProviderCredential credential = credentialRepository.findById(credentialId)
                .orElseThrow(() -> ApiException.notFound("Credential not found"));
        credential.setActive(false);
        credentialRepository.save(credential);
        auditService.record(actor.getId(), actor.getEmail(), "CREDENTIAL_DISABLED", "PROVIDER",
                providerId.toString(), "credential=" + credentialId, null);
        return view(provider);
    }

    public List<ModelView> models() {
        return jdbc.query("""
                select m.id, m.name, m.display_name, m.input_cost_per_1k, m.output_cost_per_1k,
                       m.context_window, m.enabled, p.id as provider_id, p.code as provider_code,
                       p.display_name as provider_name,
                       (select count(*) from request_logs l where l.model = m.name
                          and l.created_at >= :since and l.decision = 'ALLOWED') as requests_30d,
                       (select coalesce(sum(l.cost_usd), 0) from request_logs l where l.model = m.name
                          and l.created_at >= :since and l.decision = 'ALLOWED') as cost_30d
                from models m
                join providers p on p.id = m.provider_id
                order by p.display_name, m.name
                """, new MapSqlParameterSource("since", Timestamp.from(Instant.now().minusSeconds(30L * 24 * 3600))),
                (rs, rowNum) -> new ModelView(
                        rs.getObject("id", UUID.class),
                        rs.getString("name"),
                        rs.getString("display_name"),
                        rs.getObject("provider_id", UUID.class),
                        rs.getString("provider_code"),
                        rs.getString("provider_name"),
                        rs.getBigDecimal("input_cost_per_1k"),
                        rs.getBigDecimal("output_cost_per_1k"),
                        rs.getObject("context_window", Integer.class),
                        rs.getBoolean("enabled"),
                        rs.getLong("requests_30d"),
                        rs.getBigDecimal("cost_30d")
                ));
    }

    @Transactional
    public ModelView setModelEnabled(UUID modelId, boolean enabled, AppUser actor) {
        AiModel model = modelRepository.findById(modelId)
                .orElseThrow(() -> ApiException.notFound("Model not found"));
        model.setEnabled(enabled);
        modelRepository.saveAndFlush(model);
        auditService.record(actor.getId(), actor.getEmail(), "MODEL_TOGGLED", "MODEL",
                modelId.toString(), "model=" + model.getName() + ", enabled=" + enabled, null);
        return models().stream().filter(m -> m.id().equals(modelId)).findFirst()
                .orElseThrow(() -> ApiException.notFound("Model not found"));
    }

    @Transactional
    public ModelView createModel(CreateModelRequest request, AppUser actor) {
        Provider provider = require(request.providerId());
        String name = request.name().trim();
        if (modelRepository.findFirstByNameIgnoreCase(name).isPresent()) {
            throw ApiException.conflict("model_exists", "A model with that name already exists in the catalog");
        }
        AiModel model = new AiModel();
        model.setProvider(provider);
        model.setName(name);
        model.setDisplayName(request.displayName() == null || request.displayName().isBlank()
                ? name : request.displayName().trim());
        model.setInputCostPer1k(request.inputCostPer1k() == null ? BigDecimal.ZERO : request.inputCostPer1k());
        model.setOutputCostPer1k(request.outputCostPer1k() == null ? BigDecimal.ZERO : request.outputCostPer1k());
        model.setContextWindow(request.contextWindow());
        model.setEnabled(true);
        model.setCreatedAt(Instant.now());
        modelRepository.saveAndFlush(model);
        auditService.record(actor.getId(), actor.getEmail(), "MODEL_CREATED", "MODEL",
                model.getId().toString(), "name=" + name + ", provider=" + provider.getCode(), null);
        return models().stream().filter(m -> m.id().equals(model.getId())).findFirst()
                .orElseThrow(() -> ApiException.notFound("Model not found"));
    }

    private Provider require(UUID providerId) {
        return providerRepository.findById(providerId)
                .orElseThrow(() -> ApiException.notFound("Provider not found"));
    }

    public record ProviderView(UUID id, String code, String displayName, String baseUrl, String authType,
                               String authHeaderName, String authQueryParam, String authPrefix, boolean enabled,
                               CredentialView credential, long credentialCount, long modelCount) {
    }

    public record CredentialView(UUID id, String label, String lastFour, Instant lastRotatedAt, int keyVersion) {
    }

    public record ModelView(UUID id, String name, String displayName, UUID providerId, String providerCode,
                            String providerName, BigDecimal inputCostPer1k, BigDecimal outputCostPer1k,
                            Integer contextWindow, boolean enabled, long requests30d, BigDecimal cost30d) {
    }

    public record CreateProviderRequest(String code, String displayName, String baseUrl, String authType,
                                        String authHeaderName, String authQueryParam, String authPrefix,
                                        Boolean enabled) {
    }

    public record CreateModelRequest(UUID providerId, String name, String displayName,
                                     BigDecimal inputCostPer1k, BigDecimal outputCostPer1k,
                                     Integer contextWindow) {
    }
}

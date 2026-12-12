package io.keyvault.gateway;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.keyvault.common.ApiError;
import io.keyvault.common.ApiException;
import io.keyvault.config.AppProperties;
import io.keyvault.credential.SecretStore;
import io.keyvault.policy.PolicyEvaluation;
import io.keyvault.policy.PolicyService;
import io.keyvault.provider.AiModel;
import io.keyvault.provider.AiModelRepository;
import io.keyvault.provider.AuthType;
import io.keyvault.provider.Provider;
import io.keyvault.provider.ProviderCredential;
import io.keyvault.provider.ProviderCredentialRepository;
import io.keyvault.provider.ProviderRepository;
import io.keyvault.token.TokenPrincipal;
import io.keyvault.token.TokenService;
import io.keyvault.usage.RequestDecision;
import io.keyvault.usage.RequestLog;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

@Service
public class GatewayService {

    private static final Logger log = LoggerFactory.getLogger(GatewayService.class);
    private static final String DEFAULT_ANTHROPIC_VERSION = "2023-06-01";

    private final TokenService tokenService;
    private final PolicyService policyService;
    private final AiModelRepository modelRepository;
    private final ProviderRepository providerRepository;
    private final ProviderCredentialRepository credentialRepository;
    private final SecretStore secretStore;
    private final UpstreamClient upstreamClient;
    private final UsageExtractor usageExtractor;
    private final UsageRecorder usageRecorder;
    private final ObjectMapper objectMapper;
    private final AppProperties properties;

    public GatewayService(TokenService tokenService,
                          PolicyService policyService,
                          AiModelRepository modelRepository,
                          ProviderRepository providerRepository,
                          ProviderCredentialRepository credentialRepository,
                          SecretStore secretStore,
                          UpstreamClient upstreamClient,
                          UsageExtractor usageExtractor,
                          UsageRecorder usageRecorder,
                          ObjectMapper objectMapper,
                          AppProperties properties) {
        this.tokenService = tokenService;
        this.policyService = policyService;
        this.modelRepository = modelRepository;
        this.providerRepository = providerRepository;
        this.credentialRepository = credentialRepository;
        this.secretStore = secretStore;
        this.upstreamClient = upstreamClient;
        this.usageExtractor = usageExtractor;
        this.usageRecorder = usageRecorder;
        this.objectMapper = objectMapper;
        this.properties = properties;
    }

    public GatewayResult handle(GatewayInvocation invocation) {
        String requestId = "req_" + randomHex(8);
        long started = System.nanoTime();
        RequestLog entry = usageRecorder.newEntry(requestId);
        entry.setMethod(invocation.method());
        entry.setEndpoint(truncate(invocation.endpoint(), 240));
        entry.setClientIp(truncate(invocation.clientIp(), 64));

        TokenPrincipal principal = null;
        AiModel model = null;
        Provider provider = null;
        Map<String, String> responseHeaders = new LinkedHashMap<>();
        responseHeaders.put("X-KeyVault-Request-Id", requestId);

        try {
            principal = tokenService.authenticate(invocation.authorization());
            entry.setUserId(principal.user().getId());
            entry.setTokenId(principal.token().getId());

            if (invocation.body() != null && invocation.body().length > properties.getGateway().getMaxBodyBytes()) {
                throw new ApiException(413, "payload_too_large", "Request body exceeds the gateway limit");
            }

            String requestedModel = usageExtractor.extractModel(invocation.body());
            boolean protocolCall = invocation.protocol() != GatewayInvocation.Protocol.PROXY;

            if (protocolCall) {
                if (requestedModel == null || requestedModel.isBlank()) {
                    throw ApiException.badRequest("model_required", "Request body must include a 'model' field");
                }
                model = modelRepository.findFirstByNameIgnoreCaseAndEnabledTrue(requestedModel)
                        .orElseThrow(() -> ApiException.notFound("Model '" + requestedModel + "' is not available in the catalog"));
                provider = model.getProvider();
                if (!provider.isEnabled()) {
                    throw ApiException.forbidden("provider_disabled",
                            "Provider '" + provider.getDisplayName() + "' is currently disabled");
                }
                rejectStreaming(protocolCall, invocation.body());
                entry.setModel(model.getName());
            } else {
                provider = providerRepository.requireByCode(invocation.providerCode());
                if (!provider.isEnabled()) {
                    throw ApiException.forbidden("provider_disabled",
                            "Provider '" + provider.getDisplayName() + "' is currently disabled");
                }
                entry.setModel(requestedModel);
                if (requestedModel != null) {
                    model = modelRepository.findFirstByNameIgnoreCase(requestedModel).orElse(null);
                    if (model != null && !model.getProvider().getId().equals(provider.getId())) {
                        // A model name that belongs to another provider is not routable through this proxy.
                        model = null;
                    }
                }
            }
            if (provider != null) {
                entry.setProviderId(provider.getId());
            }

            PolicyEvaluation policy = policyService.evaluate(principal, entry.getModel(),
                    invocation.clientIp(), protocolCall);
            applyRateHeaders(responseHeaders, principal, policy);
            if (!policy.allowed()) {
                throw new ApiException(policy.httpStatus(), policy.code(), policy.message());
            }

            ProviderCredential credential = credentialRepository
                    .findFirstByProviderIdAndActiveTrueOrderByLastRotatedAtDesc(provider.getId())
                    .orElse(null);
            if (credential == null) {
                throw ApiException.unavailable("no_credential",
                        "No active credential is configured for provider '" + provider.getDisplayName() + "'");
            }

            String secret;
            try {
                secret = secretStore.open(credential.getCiphertext(), credential.getKeyVersion());
            } catch (Exception ex) {
                log.error("Credential decryption failed provider={} credential={}", provider.getCode(), credential.getId(), ex);
                throw ApiException.unavailable("credential_unavailable",
                        "The provider credential could not be decrypted");
            }

            Map<String, String> outboundHeaders = new LinkedHashMap<>(invocation.inboundHeaders());
            String path = buildPath(invocation, provider);
            applyAuth(provider, secret, outboundHeaders, protocolCall);
            path = injectQueryCredential(provider, path, secret);
            if ("anthropic".equalsIgnoreCase(provider.getCode())
                    && outboundHeaders.keySet().stream().noneMatch(h -> h.equalsIgnoreCase("anthropic-version"))) {
                outboundHeaders.put("anthropic-version", DEFAULT_ANTHROPIC_VERSION);
            }

            UpstreamResponse upstream = upstreamClient.execute(provider, path, invocation.method(),
                    invocation.body(), outboundHeaders);

            int latencyMs = elapsedMillis(started);
            entry.setStatusCode(upstream.status());
            entry.setLatencyMs(latencyMs);
            UsageExtractor.TokenUsage usage = usageExtractor.extract(upstream.body());
            entry.setPromptTokens(usage.promptTokens());
            entry.setCompletionTokens(usage.completionTokens());
            entry.setCostUsd(estimateCost(model, usage));
            if (upstream.status() >= 400) {
                entry.setDecision(RequestDecision.UPSTREAM_ERROR);
                entry.setDenialReason("upstream_" + upstream.status());
            } else {
                entry.setDecision(RequestDecision.ALLOWED);
            }
            usageRecorder.record(entry);

            responseHeaders.putAll(upstream.headers());
            responseHeaders.put("X-KeyVault-Request-Id", requestId);
            return new GatewayResult(upstream.status(), upstream.body(),
                    upstream.contentType(), responseHeaders);

        } catch (ApiException ex) {
            String retryAfter = null;
            if (principal != null) {
                applyRateHeaders(responseHeaders, principal, null);
            }
            if (ex.getStatus() == 429) {
                retryAfter = "60";
                responseHeaders.put("Retry-After", retryAfter);
            }
            entry.setStatusCode(ex.getStatus());
            entry.setDecision(RequestDecision.DENIED);
            entry.setDenialReason(truncate(ex.getCode() + ": " + ex.getMessage(), 240));
            entry.setLatencyMs(elapsedMillis(started));
            usageRecorder.record(entry);
            log.info("Gateway denied requestId={} employee={} token={} code={}",
                    requestId,
                    principal == null ? "-" : principal.user().getEmployeeCode(),
                    principal == null ? "-" : principal.token().getTokenPrefix(),
                    ex.getCode());
            ApiError error = new ApiError(ex.getCode(), ex.getMessage(), requestId, java.util.List.of(), Instant.now());
            return new GatewayResult(ex.getStatus(), serialize(error), "application/json", responseHeaders);

        } catch (Exception ex) {
            log.error("Gateway failure requestId={}", requestId, ex);
            entry.setStatusCode(500);
            entry.setDecision(RequestDecision.UPSTREAM_ERROR);
            entry.setDenialReason("internal_error");
            entry.setLatencyMs(elapsedMillis(started));
            usageRecorder.record(entry);
            ApiError error = new ApiError("internal_error", "The gateway could not complete the request",
                    requestId, java.util.List.of(), Instant.now());
            return new GatewayResult(500, serialize(error), "application/json", responseHeaders);
        }
    }

    private void rejectStreaming(boolean protocolCall, byte[] body) {
        if (!protocolCall || body == null) {
            return;
        }
        try {
            JsonNode root = objectMapper.readTree(body);
            if (root.path("stream").asBoolean(false)) {
                throw ApiException.badRequest("streaming_not_supported",
                        "Streaming responses are not enabled on this gateway build; send stream=false");
            }
        } catch (ApiException ex) {
            throw ex;
        } catch (Exception ignored) {
            // Body parsing failures are surfaced later by the upstream provider.
        }
    }

    private String buildPath(GatewayInvocation invocation, Provider provider) {
        return switch (invocation.protocol()) {
            case CHAT_COMPLETIONS -> "/chat/completions";
            case MESSAGES -> "/messages";
            case PROXY -> invocation.proxyPath() == null || invocation.proxyPath().isBlank()
                    ? "/" : invocation.proxyPath();
        };
    }

    private void applyAuth(Provider provider, String secret, Map<String, String> headers, boolean protocolCall) {
        switch (provider.getAuthType()) {
            case BEARER -> {
                String prefix = provider.getAuthPrefix() == null || provider.getAuthPrefix().isBlank()
                        ? "Bearer" : provider.getAuthPrefix();
                headers.put("Authorization", prefix + " " + secret);
            }
            case HEADER -> headers.put(
                    provider.getAuthHeaderName() == null ? "x-api-key" : provider.getAuthHeaderName(), secret);
            case QUERY -> {
                // Appended to the outbound path by injectQueryCredential().
            }
        }
    }

    /**
     * Query-parameter credentials are injected into the path before the request is sent.
     */
    public String injectQueryCredential(Provider provider, String path, String secret) {
        if (provider.getAuthType() != AuthType.QUERY || provider.getAuthQueryParam() == null) {
            return path;
        }
        String separator = path.contains("?") ? "&" : "?";
        return path + separator + provider.getAuthQueryParam() + "="
                + URLEncoder.encode(secret, StandardCharsets.UTF_8);
    }

    private BigDecimal estimateCost(AiModel model, UsageExtractor.TokenUsage usage) {
        if (model == null) {
            return BigDecimal.ZERO;
        }
        BigDecimal thousand = BigDecimal.valueOf(1000);
        BigDecimal input = model.getInputCostPer1k()
                .multiply(BigDecimal.valueOf(usage.promptTokens())).divide(thousand, 8, RoundingMode.HALF_UP);
        BigDecimal output = model.getOutputCostPer1k()
                .multiply(BigDecimal.valueOf(usage.completionTokens())).divide(thousand, 8, RoundingMode.HALF_UP);
        return input.add(output).setScale(6, RoundingMode.HALF_UP);
    }

    private void applyRateHeaders(Map<String, String> headers, TokenPrincipal principal,
                                  PolicyEvaluation policy) {
        headers.put("X-RateLimit-Limit", String.valueOf(principal.token().getRateLimitPerMin()));
        if (policy != null && policy.rate() != null) {
            headers.put("X-RateLimit-Remaining", String.valueOf(Math.max(0, policy.rate().remaining())));
        }
    }

    private byte[] serialize(Object value) {
        try {
            return objectMapper.writeValueAsBytes(value);
        } catch (Exception ex) {
            return ("{\"error\":\"internal_error\",\"message\":\""
                    + HttpStatus.INTERNAL_SERVER_ERROR.getReasonPhrase() + "\"}").getBytes(StandardCharsets.UTF_8);
        }
    }

    private int elapsedMillis(long startedNanos) {
        return (int) Math.max(1, (System.nanoTime() - startedNanos) / 1_000_000);
    }

    private static String randomHex(int bytes) {
        byte[] buffer = new byte[bytes];
        ThreadLocalRandom.current().nextBytes(buffer);
        StringBuilder sb = new StringBuilder();
        for (byte b : buffer) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    public static UUID none() {
        return null;
    }
}

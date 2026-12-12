package io.keyvault.token;

import io.keyvault.audit.AuditService;
import io.keyvault.common.ApiException;
import io.keyvault.config.AppProperties;
import io.keyvault.identity.AppUser;
import io.keyvault.identity.UserStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

@Service
public class TokenService {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String HMAC_ALGORITHM = "HmacSHA256";

    private final VirtualTokenRepository tokenRepository;
    private final AppProperties properties;
    private final AuditService auditService;

    public TokenService(VirtualTokenRepository tokenRepository,
                        AppProperties properties,
                        AuditService auditService) {
        this.tokenRepository = tokenRepository;
        this.properties = properties;
        this.auditService = auditService;
    }

    @Transactional
    public IssuedToken create(AppUser user, String name, String allowedModels, Integer rateLimitPerMinute,
                              BigDecimal monthlyBudgetUsd, String ipAllowlist, Instant expiresAt) {
        long active = tokenRepository.countByUserIdAndRevokedAtIsNull(user.getId());
        int max = properties.getPolicy().getMaxActiveTokensPerUser();
        if (active >= max) {
            throw ApiException.conflict("token_limit_reached",
                    "Maximum of " + max + " active virtual keys per employee");
        }
        if (expiresAt != null && expiresAt.isBefore(Instant.now())) {
            throw ApiException.badRequest("invalid_expiry", "Expiry must be in the future");
        }

        String raw = generateRawToken();
        VirtualToken token = new VirtualToken();
        token.setUser(user);
        token.setName(name.trim());
        token.setTokenPrefix(prefixOf(raw));
        token.setTokenHash(hash(raw));
        token.setAllowedModels(normalizeModels(allowedModels));
        token.setRateLimitPerMin(rateLimitPerMinute == null
                ? properties.getPolicy().getDefaultRateLimitPerMinute() : rateLimitPerMinute);
        token.setMonthlyBudgetUsd(monthlyBudgetUsd == null ? BigDecimal.ZERO : monthlyBudgetUsd);
        token.setIpAllowlist(normalizeIpList(ipAllowlist));
        token.setExpiresAt(expiresAt);
        tokenRepository.saveAndFlush(token);

        auditService.record(user.getId(), user.getEmail(), "TOKEN_CREATED", "VIRTUAL_TOKEN",
                token.getId().toString(), "name=" + token.getName() + ", prefix=" + token.getTokenPrefix(),
                null);
        return new IssuedToken(raw, token);
    }

    @Transactional
    public void revoke(VirtualToken token, String reason, AppUser actor) {
        if (token.isRevoked()) {
            return;
        }
        token.setRevokedAt(Instant.now());
        token.setRevokedReason(reason == null ? "Revoked by administrator" : reason);
        tokenRepository.save(token);
        auditService.record(actor.getId(), actor.getEmail(), "TOKEN_REVOKED", "VIRTUAL_TOKEN",
                token.getId().toString(), "prefix=" + token.getTokenPrefix() + ", reason=" + token.getRevokedReason(),
                null);
    }

    @Transactional
    public int revokeAllForUser(AppUser user, String reason, AppUser actor) {
        List<VirtualToken> active = tokenRepository.findAllByRevokedAtIsNullAndUserId(user.getId());
        for (VirtualToken token : active) {
            token.setRevokedAt(Instant.now());
            token.setRevokedReason(reason);
        }
        tokenRepository.saveAll(active);
        if (!active.isEmpty()) {
            auditService.record(actor.getId(), actor.getEmail(), "TOKENS_REVOKED_BULK", "USER",
                    user.getId().toString(), "count=" + active.size() + ", reason=" + reason, null);
        }
        return active.size();
    }

    /**
     * Authenticates an opaque bearer token. The database is authoritative, so revocation and
     * employee status changes take effect on the very next request.
     */
    @Transactional
    public TokenPrincipal authenticate(String authorizationHeader) {
        String raw = extractBearer(authorizationHeader);
        VirtualToken token = tokenRepository.findByTokenHash(hash(raw))
                .orElseThrow(() -> ApiException.unauthorized("Invalid virtual key"));
        if (token.isRevoked()) {
            throw ApiException.unauthorized("This virtual key has been revoked");
        }
        if (token.isExpired()) {
            throw ApiException.unauthorized("This virtual key has expired");
        }
        AppUser user = token.getUser();
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw ApiException.forbidden("account_inactive", "Employee account is not active");
        }
        return TokenPrincipal.of(token);
    }

    public String generateRawToken() {
        byte[] entropy = new byte[30];
        RANDOM.nextBytes(entropy);
        String body = Base64.getUrlEncoder().withoutPadding().encodeToString(entropy);
        return "kv_" + properties.getEnvironment() + "_" + body;
    }

    public String hash(String rawToken) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(properties.getTokenPepper().getBytes(StandardCharsets.UTF_8), HMAC_ALGORITHM));
            return HexFormat.of().formatHex(mac.doFinal(rawToken.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException("Unable to hash token", ex);
        }
    }

    public static String prefixOf(String rawToken) {
        int end = Math.min(rawToken.length(), 16);
        return rawToken.substring(0, end);
    }

    private String normalizeModels(String allowedModels) {
        if (allowedModels == null || allowedModels.isBlank()) {
            return VirtualToken.ALL_MODELS;
        }
        String cleaned = String.join(",", java.util.Arrays.stream(allowedModels.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .distinct()
                .toList());
        return cleaned.isEmpty() ? VirtualToken.ALL_MODELS : cleaned;
    }

    private String normalizeIpList(String ipAllowlist) {
        if (ipAllowlist == null || ipAllowlist.isBlank()) {
            return null;
        }
        return String.join(",", java.util.Arrays.stream(ipAllowlist.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .distinct()
                .toList());
    }

    private String extractBearer(String header) {
        if (header == null || header.isBlank()) {
            throw ApiException.unauthorized("Missing Authorization header. Send 'Authorization: Bearer <virtual key>'.");
        }
        String trimmed = header.trim();
        if (trimmed.regionMatches(true, 0, "Bearer ", 0, 7)) {
            trimmed = trimmed.substring(7).trim();
        }
        if (!trimmed.startsWith("kv_")) {
            throw ApiException.unauthorized("Invalid virtual key");
        }
        return trimmed;
    }

    public static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    public Instant defaultExpiry() {
        return Instant.now().plus(90, ChronoUnit.DAYS);
    }

    public List<VirtualToken> all() {
        return tokenRepository.findAllByOrderByCreatedAtDesc();
    }
}

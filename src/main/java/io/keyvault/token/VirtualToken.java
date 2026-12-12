package io.keyvault.token;

import io.keyvault.identity.AppUser;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "virtual_tokens")
@Getter
@Setter
@NoArgsConstructor
public class VirtualToken {

    public static final String ALL_MODELS = "*";

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private AppUser user;

    @Column(nullable = false, length = 120)
    private String name;

    /** Non-secret lookup prefix shown in dashboards and audit logs. */
    @Column(name = "token_prefix", nullable = false, length = 32)
    private String tokenPrefix;

    /** HMAC-SHA256(pepper, rawToken), hex encoded. */
    @Column(name = "token_hash", nullable = false, unique = true, length = 64)
    private String tokenHash;

    @Column(name = "allowed_models", nullable = false, length = 512)
    private String allowedModels = ALL_MODELS;

    @Column(name = "rate_limit_per_min", nullable = false)
    private int rateLimitPerMin = 60;

    @Column(name = "monthly_budget_usd", nullable = false, precision = 12, scale = 2)
    private BigDecimal monthlyBudgetUsd = BigDecimal.ZERO;

    @Column(name = "ip_allowlist", length = 512)
    private String ipAllowlist;

    @Column(name = "expires_at")
    private Instant expiresAt;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    @Column(name = "revoked_reason", length = 240)
    private String revokedReason;

    @Column(name = "last_used_at")
    private Instant lastUsedAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    public boolean isRevoked() {
        return revokedAt != null;
    }

    public boolean isExpired() {
        return expiresAt != null && expiresAt.isBefore(Instant.now());
    }

    public boolean allowsModel(String model) {
        if (allowedModels == null || allowedModels.isBlank() || ALL_MODELS.equals(allowedModels.trim())) {
            return true;
        }
        return modelList().stream().anyMatch(m -> m.equalsIgnoreCase(model));
    }

    public List<String> modelList() {
        if (allowedModels == null || allowedModels.isBlank()) {
            return List.of();
        }
        return Arrays.stream(allowedModels.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }

    public List<String> ipList() {
        if (ipAllowlist == null || ipAllowlist.isBlank()) {
            return List.of();
        }
        return Arrays.stream(ipAllowlist.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }

    public String status() {
        if (isRevoked()) {
            return "REVOKED";
        }
        if (isExpired()) {
            return "EXPIRED";
        }
        return "ACTIVE";
    }
}

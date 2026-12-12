package io.keyvault.usage;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * One row per gateway invocation, including denials. This is the system of record for
 * usage analytics, cost attribution, and per-request forensics.
 */
@Entity
@Table(name = "request_logs")
@Getter
@Setter
@NoArgsConstructor
public class RequestLog {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "request_id", nullable = false, length = 48)
    private String requestId;

    @Column(name = "user_id")
    private UUID userId;

    @Column(name = "token_id")
    private UUID tokenId;

    @Column(name = "provider_id")
    private UUID providerId;

    @Column(length = 120)
    private String model;

    @Column(nullable = false, length = 240)
    private String endpoint;

    @Column(nullable = false, length = 12)
    private String method;

    @Column(name = "status_code", nullable = false)
    private int statusCode;

    @Column(name = "prompt_tokens", nullable = false)
    private int promptTokens;

    @Column(name = "completion_tokens", nullable = false)
    private int completionTokens;

    @Column(name = "cost_usd", nullable = false, precision = 14, scale = 6)
    private BigDecimal costUsd = BigDecimal.ZERO;

    @Column(name = "latency_ms", nullable = false)
    private int latencyMs;

    @Column(name = "client_ip", length = 64)
    private String clientIp;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 24)
    private RequestDecision decision;

    @Column(name = "denial_reason", length = 240)
    private String denialReason;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();
}

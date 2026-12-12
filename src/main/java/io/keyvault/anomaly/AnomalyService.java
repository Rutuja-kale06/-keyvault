package io.keyvault.anomaly;

import io.keyvault.audit.AuditService;
import io.keyvault.common.ApiException;
import io.keyvault.token.VirtualToken;
import io.keyvault.token.VirtualTokenRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Statistical usage-anomaly detection. Compares each virtual key's request volume in the
 * last 15 minutes against its own 7-day baseline and raises an alert on a sustained burst.
 * Deliberately threshold-based rather than ML: predictable, explainable, and tunable.
 */
@Service
public class AnomalyService {

    private static final Logger log = LoggerFactory.getLogger(AnomalyService.class);
    private static final Duration WINDOW = Duration.ofMinutes(15);
    private static final int MIN_OBSERVED = 20;
    private static final double MULTIPLIER = 4.0;

    private final JdbcTemplate jdbc;
    private final AnomalyAlertRepository alertRepository;
    private final VirtualTokenRepository tokenRepository;
    private final AuditService auditService;

    public AnomalyService(JdbcTemplate jdbc,
                          AnomalyAlertRepository alertRepository,
                          VirtualTokenRepository tokenRepository,
                          AuditService auditService) {
        this.jdbc = jdbc;
        this.alertRepository = alertRepository;
        this.tokenRepository = tokenRepository;
        this.auditService = auditService;
    }

    @Scheduled(initialDelay = 180_000, fixedDelay = 600_000)
    public void scheduledScan() {
        try {
            scan();
        } catch (Exception ex) {
            log.warn("Scheduled anomaly scan failed", ex);
        }
    }

    @Transactional
    public List<AnomalyAlert> scan() {
        Instant now = Instant.now();
        Timestamp windowStart = Timestamp.from(now.minus(WINDOW));
        Timestamp baselineStart = Timestamp.from(now.minus(Duration.ofDays(7)));

        List<TokenBurst> bursts = jdbc.query("""
                select token_id, count(*) as hits
                from request_logs
                where created_at >= ? and decision = 'ALLOWED' and token_id is not null
                group by token_id
                having count(*) >= ?
                """, (rs, rowNum) -> new TokenBurst(
                        rs.getObject("token_id", UUID.class), rs.getLong("hits")),
                windowStart, MIN_OBSERVED);

        List<AnomalyAlert> created = new ArrayList<>();
        for (TokenBurst burst : bursts) {
            VirtualToken token = tokenRepository.findById(burst.tokenId()).orElse(null);
            if (token == null || token.isRevoked()) {
                continue;
            }
            Long baselineTotal = jdbc.queryForObject("""
                    select count(*) from request_logs
                    where token_id = ? and created_at >= ? and created_at < ? and decision = 'ALLOWED'
                    """, Long.class, burst.tokenId(), baselineStart, windowStart);
            double baselinePerWindow = baselineTotal == null ? 0 : baselineTotal / (7.0 * 24 * 4);
            double threshold = Math.max(MIN_OBSERVED, baselinePerWindow * MULTIPLIER);
            if (burst.hits() <= threshold) {
                continue;
            }
            boolean alreadyOpen = alertRepository.existsByTokenIdAndStatusAndCreatedAtAfter(
                    burst.tokenId(), AlertStatus.OPEN, now.minus(Duration.ofHours(6)));
            if (alreadyOpen) {
                continue;
            }

            AnomalyAlert alert = new AnomalyAlert();
            alert.setTokenId(burst.tokenId());
            alert.setUserId(token.getUser().getId());
            alert.setAlertType("REQUEST_BURST");
            alert.setSeverity(burst.hits() > threshold * 2 ? AlertSeverity.HIGH : AlertSeverity.MEDIUM);
            alert.setMessage(String.format(
                    "Virtual key '%s' (%s) issued %d requests in 15 minutes against a 7-day baseline of %d.",
                    token.getName(), token.getTokenPrefix(), burst.hits(), Math.round(baselinePerWindow)));
            alert.setObservedValue(BigDecimal.valueOf(burst.hits()));
            alert.setBaselineValue(BigDecimal.valueOf(baselinePerWindow).setScale(2, RoundingMode.HALF_UP));
            alert.setStatus(AlertStatus.OPEN);
            alert.setCreatedAt(now);
            alertRepository.save(alert);
            created.add(alert);
            auditService.record(null, "system:anomaly-detector", "ANOMALY_DETECTED", "VIRTUAL_TOKEN",
                    burst.tokenId().toString(),
                    "type=REQUEST_BURST, observed=" + burst.hits() + ", baseline=" + Math.round(baselinePerWindow),
                    null);
            log.info("Anomaly detected token={} observed={} baseline={}", token.getTokenPrefix(),
                    burst.hits(), Math.round(baselinePerWindow));
        }
        return created;
    }

    @Transactional
    public AnomalyAlert acknowledge(UUID alertId, UUID actorId, String actorEmail) {
        AnomalyAlert alert = alertRepository.findById(alertId)
                .orElseThrow(() -> ApiException.notFound("Alert not found"));
        if (alert.getStatus() == AlertStatus.OPEN) {
            alert.setStatus(AlertStatus.ACKNOWLEDGED);
            alert.setAcknowledgedAt(Instant.now());
            alertRepository.save(alert);
            auditService.record(actorId, actorEmail, "ALERT_ACKNOWLEDGED", "ALERT", alertId.toString(), null, null);
        }
        return alert;
    }

    @Transactional
    public AnomalyAlert resolve(UUID alertId, UUID actorId, String actorEmail) {
        AnomalyAlert alert = alertRepository.findById(alertId)
                .orElseThrow(() -> ApiException.notFound("Alert not found"));
        alert.setStatus(AlertStatus.RESOLVED);
        alert.setResolvedAt(Instant.now());
        alertRepository.save(alert);
        auditService.record(actorId, actorEmail, "ALERT_RESOLVED", "ALERT", alertId.toString(), null, null);
        return alert;
    }

    public List<AnomalyAlert> recent() {
        return alertRepository.findTop20ByOrderByCreatedAtDesc();
    }

    public List<AnomalyAlert> open() {
        return alertRepository.findAllByStatusOrderByCreatedAtDesc(AlertStatus.OPEN);
    }

    public long openCount() {
        return alertRepository.countByStatus(AlertStatus.OPEN);
    }

    private record TokenBurst(UUID tokenId, long hits) {
    }
}

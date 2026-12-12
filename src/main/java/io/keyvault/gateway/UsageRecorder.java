package io.keyvault.gateway;

import io.keyvault.config.AppProperties;
import io.keyvault.usage.RequestDecision;
import io.keyvault.usage.RequestLog;
import io.keyvault.usage.RequestLogRepository;
import io.keyvault.token.TokenService;
import io.keyvault.token.VirtualTokenRepository;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Service
public class UsageRecorder {

    private static final Logger log = LoggerFactory.getLogger(UsageRecorder.class);

    private final RequestLogRepository requestLogRepository;
    private final VirtualTokenRepository tokenRepository;
    private final MeterRegistry meterRegistry;
    private final AppProperties properties;

    public UsageRecorder(RequestLogRepository requestLogRepository,
                         VirtualTokenRepository tokenRepository,
                         MeterRegistry meterRegistry,
                         AppProperties properties) {
        this.requestLogRepository = requestLogRepository;
        this.tokenRepository = tokenRepository;
        this.meterRegistry = meterRegistry;
        this.properties = properties;
    }

    /**
     * Persists the request record in its own transaction so analytics survive any later
     * failure in the response pipeline.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(RequestLog entry) {
        try {
            requestLogRepository.save(entry);
            if (entry.getTokenId() != null) {
                tokenRepository.touch(entry.getTokenId(), Instant.now());
            }
            meterRegistry.counter("keyvault.gateway.requests",
                            "decision", entry.getDecision().name())
                    .increment();
            meterRegistry.timer("keyvault.gateway.latency").record(
                    java.time.Duration.ofMillis(entry.getLatencyMs()));
        } catch (Exception ex) {
            log.error("Failed to persist usage record requestId={}", entry.getRequestId(), ex);
        }
    }

    public RequestLog newEntry(String requestId) {
        RequestLog entry = new RequestLog();
        entry.setRequestId(requestId);
        entry.setDecision(RequestDecision.DENIED);
        entry.setCreatedAt(Instant.now());
        return entry;
    }

    public void auditDeniedToken(String requestId, String reason) {
        log.warn("Gateway denied request requestId={} reason={}", requestId, reason);
    }
}

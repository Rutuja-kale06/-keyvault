package io.keyvault.anomaly;

import io.keyvault.auth.CurrentUser;
import io.keyvault.identity.AppUser;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/admin")
public class AnomalyController {

    private final AnomalyService anomalyService;
    private final CurrentUser currentUser;

    public AnomalyController(AnomalyService anomalyService, CurrentUser currentUser) {
        this.anomalyService = anomalyService;
        this.currentUser = currentUser;
    }

    @GetMapping("/alerts")
    public List<AlertView> alerts() {
        return anomalyService.recent().stream().map(AlertView::from).toList();
    }

    @PostMapping("/alerts/{id}/acknowledge")
    public AlertView acknowledge(@PathVariable UUID id, Authentication authentication) {
        AppUser actor = currentUser.require(authentication);
        return AlertView.from(anomalyService.acknowledge(id, actor.getId(), actor.getEmail()));
    }

    @PostMapping("/alerts/{id}/resolve")
    public AlertView resolve(@PathVariable UUID id, Authentication authentication) {
        AppUser actor = currentUser.require(authentication);
        return AlertView.from(anomalyService.resolve(id, actor.getId(), actor.getEmail()));
    }

    @PostMapping("/anomalies/scan")
    public ScanResult scan() {
        List<AnomalyAlert> created = anomalyService.scan();
        return new ScanResult(created.size(), created.stream().map(AlertView::from).toList());
    }

    public record AlertView(UUID id, UUID userId, UUID tokenId, String type, String severity, String message,
                            BigDecimal observedValue, BigDecimal baselineValue, String status,
                            Instant createdAt, Instant acknowledgedAt, Instant resolvedAt) {
        static AlertView from(AnomalyAlert alert) {
            return new AlertView(alert.getId(), alert.getUserId(), alert.getTokenId(), alert.getAlertType(),
                    alert.getSeverity().name(), alert.getMessage(), alert.getObservedValue(),
                    alert.getBaselineValue(), alert.getStatus().name(), alert.getCreatedAt(),
                    alert.getAcknowledgedAt(), alert.getResolvedAt());
        }
    }

    public record ScanResult(int alertsCreated, List<AlertView> alerts) {
    }
}

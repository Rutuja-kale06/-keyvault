package io.keyvault.anomaly;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface AnomalyAlertRepository extends JpaRepository<AnomalyAlert, UUID> {

    List<AnomalyAlert> findTop20ByOrderByCreatedAtDesc();

    List<AnomalyAlert> findAllByStatusOrderByCreatedAtDesc(AlertStatus status);

    long countByStatus(AlertStatus status);

    boolean existsByTokenIdAndStatusAndCreatedAtAfter(UUID tokenId, AlertStatus status, Instant after);
}

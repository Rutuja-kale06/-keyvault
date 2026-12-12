package io.keyvault.usage;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface RequestLogRepository extends JpaRepository<RequestLog, UUID> {

    long countByCreatedAtAfter(Instant since);

    long countByCreatedAtAfterAndDecision(Instant since, RequestDecision decision);

    List<RequestLog> findTop20ByOrderByCreatedAtDesc();

    long countByTokenId(UUID tokenId);
}

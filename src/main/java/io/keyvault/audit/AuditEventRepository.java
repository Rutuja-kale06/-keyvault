package io.keyvault.audit;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AuditEventRepository extends JpaRepository<AuditEvent, Long> {

    Optional<AuditEvent> findTopByOrderBySeqDesc();

    Optional<AuditEvent> findBySeq(Long seq);

    Page<AuditEvent> findAllByOrderBySeqDesc(Pageable pageable);

    List<AuditEvent> findAllByOrderBySeqAsc();

    List<AuditEvent> findAllByActionTypeOrderBySeqDesc(String actionType);

    long countByActorId(UUID actorId);
}

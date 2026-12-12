package io.keyvault.audit;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

/**
 * Append-only, hash-chained audit record. Each row commits to the hash of its predecessor,
 * so silent edits or deletions break chain verification.
 */
@Entity
@Table(name = "audit_events")
@Getter
@Setter
@NoArgsConstructor
public class AuditEvent {

    @Id
    @Column(name = "seq")
    private Long seq;

    @Column(nullable = false, unique = true)
    private UUID id = UUID.randomUUID();

    @Column(name = "actor_id")
    private UUID actorId;

    @Column(name = "actor_email", length = 190)
    private String actorEmail;

    @Column(name = "action_type", nullable = false, length = 64)
    private String actionType;

    @Column(name = "target_type", length = 48)
    private String targetType;

    @Column(name = "target_id", length = 80)
    private String targetId;

    @Column(columnDefinition = "text")
    private String metadata;

    @Column(length = 64)
    private String ip;

    @Column(name = "prev_hash", nullable = false, length = 64)
    private String prevHash;

    @Column(nullable = false, length = 64)
    private String hash;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
}

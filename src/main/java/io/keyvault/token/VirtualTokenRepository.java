package io.keyvault.token;

import io.keyvault.identity.AppUser;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface VirtualTokenRepository extends JpaRepository<VirtualToken, UUID> {

    @EntityGraph(attributePaths = {"user", "user.department"})
    Optional<VirtualToken> findByTokenHash(String tokenHash);

    @EntityGraph(attributePaths = {"user", "user.department"})
    List<VirtualToken> findAllByUserIdOrderByCreatedAtDesc(UUID userId);

    @EntityGraph(attributePaths = {"user", "user.department"})
    List<VirtualToken> findAllByOrderByCreatedAtDesc();

    long countByUserIdAndRevokedAtIsNull(UUID userId);

    @Query("select t from VirtualToken t where t.revokedAt is null and t.expiresAt is not null and t.expiresAt < CURRENT_TIMESTAMP")
    List<VirtualToken> findExpired();

    @EntityGraph(attributePaths = {"user", "user.department"})
    List<VirtualToken> findAllByRevokedAtIsNullAndUserId(UUID userId);

    @Modifying
    @Query("update VirtualToken t set t.lastUsedAt = :at where t.id = :id")
    int touch(@Param("id") UUID id, @Param("at") Instant at);
}

package io.keyvault.provider;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AiModelRepository extends JpaRepository<AiModel, UUID> {

    @EntityGraph(attributePaths = "provider")
    Optional<AiModel> findFirstByNameIgnoreCaseAndEnabledTrue(String name);

    @EntityGraph(attributePaths = "provider")
    Optional<AiModel> findFirstByNameIgnoreCase(String name);

    @EntityGraph(attributePaths = "provider")
    List<AiModel> findAllByOrderByNameAsc();

    @EntityGraph(attributePaths = "provider")
    List<AiModel> findAllByProviderIdOrderByNameAsc(UUID providerId);

    long countByProviderId(UUID providerId);

    @Query("select m from AiModel m join fetch m.provider p where m.enabled = true and p.enabled = true order by m.name")
    List<AiModel> findAllRoutable();
}

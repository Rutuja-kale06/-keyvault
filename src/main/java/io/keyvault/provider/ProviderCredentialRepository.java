package io.keyvault.provider;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ProviderCredentialRepository extends JpaRepository<ProviderCredential, UUID> {

    Optional<ProviderCredential> findFirstByProviderIdAndActiveTrueOrderByLastRotatedAtDesc(UUID providerId);

    List<ProviderCredential> findAllByProviderIdOrderByCreatedAtDesc(UUID providerId);

    long countByProviderIdAndActiveTrue(UUID providerId);
}

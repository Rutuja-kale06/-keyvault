package io.keyvault.provider;

import io.keyvault.common.ApiException;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ProviderRepository extends JpaRepository<Provider, UUID> {

    Optional<Provider> findByCodeIgnoreCase(String code);

    List<Provider> findAllByOrderByDisplayNameAsc();

    default Provider requireByCode(String code) {
        return findByCodeIgnoreCase(code)
                .orElseThrow(() -> ApiException.notFound("Unknown provider: " + code));
    }
}

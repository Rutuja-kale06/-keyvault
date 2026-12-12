package io.keyvault.identity;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AppUserRepository extends JpaRepository<AppUser, UUID> {

    @EntityGraph(attributePaths = "department")
    Optional<AppUser> findByEmailIgnoreCase(String email);

    @EntityGraph(attributePaths = "department")
    Optional<AppUser> findByEmployeeCode(String employeeCode);

    @EntityGraph(attributePaths = "department")
    List<AppUser> findAllByOrderByEmployeeCodeAsc();

    @Query("select count(u) from AppUser u where u.status = 'ACTIVE'")
    long countActive();
}

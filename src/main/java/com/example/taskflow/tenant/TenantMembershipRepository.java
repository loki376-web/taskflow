package com.example.taskflow.tenant;

import com.example.taskflow.common.security.Role;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TenantMembershipRepository extends JpaRepository<TenantMembership, UUID> {

    @EntityGraph(attributePaths = {"tenant"})
    List<TenantMembership> findAllByUserIdOrderByCreatedAtAsc(UUID userId);

    @EntityGraph(attributePaths = {"tenant", "user"})
    Optional<TenantMembership> findByTenantIdAndUserId(UUID tenantId, UUID userId);

    boolean existsByTenantIdAndUserId(UUID tenantId, UUID userId);

    long countByTenantIdAndRole(UUID tenantId, Role role);
}

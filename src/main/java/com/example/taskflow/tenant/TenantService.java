package com.example.taskflow.tenant;

import com.example.taskflow.audit.AuditService;
import com.example.taskflow.common.exception.BadRequestException;
import com.example.taskflow.common.exception.ConflictException;
import com.example.taskflow.common.exception.ForbiddenException;
import com.example.taskflow.common.exception.ResourceNotFoundException;
import com.example.taskflow.common.security.AuthenticatedUser;
import com.example.taskflow.common.security.Role;
import com.example.taskflow.common.security.SecurityUtils;
import com.example.taskflow.common.tenant.TenantContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.UUID;

@Service
public class TenantService {

    private final TenantRepository tenantRepository;
    private final UserRepository userRepository;
    private final TenantMembershipRepository membershipRepository;
    private final AuditService auditService;

    public TenantService(TenantRepository tenantRepository,
                         UserRepository userRepository,
                         TenantMembershipRepository membershipRepository,
                         AuditService auditService) {
        this.tenantRepository = tenantRepository;
        this.userRepository = userRepository;
        this.membershipRepository = membershipRepository;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public TenantResponse getCurrentTenant() {
        UUID tenantId = TenantContext.requireTenantId();
        Tenant tenant = tenantRepository.findById(tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("Tenant not found"));
        return TenantResponse.from(tenant);
    }

    @Transactional
    public MemberResponse addMember(AddMemberRequest request) {
        AuthenticatedUser actor = SecurityUtils.currentUser();
        UUID tenantId = TenantContext.requireTenantId();

        if (actor.role() == Role.ADMIN && request.role() == Role.OWNER) {
            throw new ForbiddenException("Only an OWNER can grant the OWNER role");
        }

        Tenant tenant = tenantRepository.findById(tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("Tenant not found"));
        User user = userRepository.findByEmailIgnoreCase(request.email().trim())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "No registered user found with email: " + request.email().trim()));

        if (membershipRepository.existsByTenantIdAndUserId(tenantId, user.getId())) {
            throw new ConflictException("MEMBER_ALREADY_EXISTS", "User is already a member of this tenant");
        }

        TenantMembership saved = membershipRepository.save(new TenantMembership(tenant, user, request.role()));

        auditService.record(
                tenantId,
                actor.userId(),
                "MEMBER_ADDED",
                "TENANT_MEMBERSHIP",
                saved.getId(),
                Map.of("memberUserId", user.getId().toString(), "role", request.role().name())
        );

        return MemberResponse.from(saved);
    }

    @Transactional
    public MemberResponse updateMemberRole(UUID targetUserId, UpdateMemberRoleRequest request) {
        AuthenticatedUser actor = SecurityUtils.currentUser();
        UUID tenantId = TenantContext.requireTenantId();

        TenantMembership membership = membershipRepository.findByTenantIdAndUserId(tenantId, targetUserId)
                .orElseThrow(() -> new ResourceNotFoundException("Member not found in current tenant"));

        Role previousRole = membership.getRole();
        if (previousRole == Role.OWNER && request.role() != Role.OWNER) {
            long ownerCount = membershipRepository.countByTenantIdAndRole(tenantId, Role.OWNER);
            if (ownerCount <= 1) {
                throw new BadRequestException("Cannot demote the last OWNER of the tenant");
            }
        }

        membership.setRole(request.role());
        TenantMembership saved = membershipRepository.save(membership);

        auditService.record(
                tenantId,
                actor.userId(),
                "ROLE_UPDATED",
                "TENANT_MEMBERSHIP",
                saved.getId(),
                Map.of(
                        "memberUserId", targetUserId.toString(),
                        "previousRole", previousRole.name(),
                        "newRole", request.role().name()
                )
        );

        return MemberResponse.from(saved);
    }

    @Transactional
    public void deleteCurrentTenant() {
        AuthenticatedUser actor = SecurityUtils.currentUser();
        UUID tenantId = TenantContext.requireTenantId();

        Tenant tenant = tenantRepository.findById(tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("Tenant not found"));

        auditService.record(
                tenantId,
                actor.userId(),
                "TENANT_DELETED",
                "TENANT",
                tenantId,
                Map.of("slug", tenant.getSlug(), "name", tenant.getName())
        );

        tenantRepository.delete(tenant);
    }
}

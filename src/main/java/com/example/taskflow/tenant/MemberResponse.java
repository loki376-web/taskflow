package com.example.taskflow.tenant;

import com.example.taskflow.common.security.Role;

import java.time.Instant;
import java.util.UUID;

public record MemberResponse(
        UUID membershipId,
        UUID tenantId,
        UUID userId,
        String email,
        String fullName,
        Role role,
        Instant joinedAt
) {
    public static MemberResponse from(TenantMembership membership) {
        User user = membership.getUser();
        return new MemberResponse(
                membership.getId(),
                membership.getTenant().getId(),
                user.getId(),
                user.getEmail(),
                user.getFullName(),
                membership.getRole(),
                membership.getCreatedAt()
        );
    }
}

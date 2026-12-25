package com.example.taskflow.tenant;

import com.example.taskflow.common.security.Role;

import java.util.UUID;

public record TenantSummaryResponse(
        UUID id,
        String name,
        String slug,
        Role role
) {
    public static TenantSummaryResponse from(TenantMembership membership) {
        Tenant tenant = membership.getTenant();
        return new TenantSummaryResponse(tenant.getId(), tenant.getName(), tenant.getSlug(), membership.getRole());
    }
}

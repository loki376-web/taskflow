package com.example.taskflow.auth;

import com.example.taskflow.common.security.Role;
import com.example.taskflow.tenant.TenantSummaryResponse;

import java.util.List;
import java.util.UUID;

public record AuthResponse(
        String accessToken,
        String refreshToken,
        String tokenType,
        long expiresIn,
        UUID activeTenantId,
        Role activeRole,
        List<TenantSummaryResponse> tenants
) {
    public static AuthResponse bearer(String accessToken,
                                      String refreshToken,
                                      long expiresIn,
                                      UUID activeTenantId,
                                      Role activeRole,
                                      List<TenantSummaryResponse> tenants) {
        return new AuthResponse(accessToken, refreshToken, "Bearer", expiresIn, activeTenantId, activeRole, tenants);
    }
}

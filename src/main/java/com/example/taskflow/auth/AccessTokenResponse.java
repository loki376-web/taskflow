package com.example.taskflow.auth;

import com.example.taskflow.common.security.Role;

import java.util.UUID;

public record AccessTokenResponse(
        String accessToken,
        String tokenType,
        long expiresIn,
        UUID activeTenantId,
        Role activeRole
) {
    public static AccessTokenResponse bearer(String accessToken,
                                             long expiresIn,
                                             UUID activeTenantId,
                                             Role activeRole) {
        return new AccessTokenResponse(accessToken, "Bearer", expiresIn, activeTenantId, activeRole);
    }
}

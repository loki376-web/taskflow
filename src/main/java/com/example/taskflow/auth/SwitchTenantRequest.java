package com.example.taskflow.auth;

import jakarta.validation.constraints.NotNull;

import java.util.UUID;

public record SwitchTenantRequest(
        @NotNull(message = "tenantId is required")
        UUID tenantId
) {
}

package com.example.taskflow.tenant;

import com.example.taskflow.common.security.Role;
import jakarta.validation.constraints.NotNull;

public record UpdateMemberRoleRequest(
        @NotNull(message = "Role is required")
        Role role
) {
}

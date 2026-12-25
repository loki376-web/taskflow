package com.example.taskflow.project;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public record ProjectResponse(
        UUID id,
        UUID tenantId,
        String name,
        String description,
        Map<String, String> customFieldSchema,
        UUID createdBy,
        Instant createdAt
) {
    public static ProjectResponse from(Project project) {
        return new ProjectResponse(
                project.getId(),
                project.getTenantId(),
                project.getName(),
                project.getDescription(),
                Map.copyOf(project.getCustomFieldSchema()),
                project.getCreatedBy(),
                project.getCreatedAt()
        );
    }
}

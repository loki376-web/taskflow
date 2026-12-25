package com.example.taskflow.task;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

public record TaskResponse(
        UUID id,
        UUID tenantId,
        UUID projectId,
        String title,
        String description,
        TaskStatus status,
        UUID assigneeId,
        UUID createdBy,
        Map<String, Object> customFields,
        Long version,
        Instant createdAt,
        Instant updatedAt
) {
    public static TaskResponse from(Task task) {
        Map<String, Object> copy = task.getCustomFields() != null
                ? Collections.unmodifiableMap(new LinkedHashMap<>(task.getCustomFields()))
                : Map.of();
        return new TaskResponse(
                task.getId(),
                task.getTenantId(),
                task.getProjectId(),
                task.getTitle(),
                task.getDescription(),
                task.getStatus(),
                task.getAssigneeId(),
                task.getCreatedBy(),
                copy,
                task.getVersion(),
                task.getCreatedAt(),
                task.getUpdatedAt()
        );
    }
}

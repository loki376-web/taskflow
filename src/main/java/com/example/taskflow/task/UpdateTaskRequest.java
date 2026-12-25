package com.example.taskflow.task;

import jakarta.validation.constraints.Size;

import java.util.Map;
import java.util.UUID;

public record UpdateTaskRequest(
        @Size(max = 255, message = "Task title must not exceed 255 characters")
        String title,

        String description,

        TaskStatus status,

        UUID assigneeId,

        Map<String, Object> customFields,

        Long version
) {
}

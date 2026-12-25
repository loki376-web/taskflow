package com.example.taskflow.project;

import jakarta.validation.constraints.NotNull;

import java.util.Map;

public record UpdateProjectSchemaRequest(
        @NotNull(message = "customFieldSchema is required")
        Map<String, String> customFieldSchema
) {
}

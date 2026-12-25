package com.example.taskflow.task;

import com.example.taskflow.common.exception.BadRequestException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Tasks", description = "Task CRUD with JSONB custom field validation, filtering, and optimistic locking")
public class TaskController {

    private static final Pattern CUSTOM_PARAM_PATTERN = Pattern.compile("^custom\\[(.+)]$");

    private final TaskService taskService;

    public TaskController(TaskService taskService) {
        this.taskService = taskService;
    }

    @PostMapping("/projects/{projectId}/tasks")
    @PreAuthorize("hasAnyRole('OWNER', 'ADMIN', 'MEMBER')")
    @Operation(summary = "Create a task under a project (validates custom_fields against project schema)")
    public ResponseEntity<TaskResponse> createTask(@PathVariable UUID projectId,
                                                   @Valid @RequestBody CreateTaskRequest request) {
        TaskResponse created = taskService.createTask(projectId, request);
        return ResponseEntity.status(HttpStatus.CREATED)
                .eTag("\"" + created.version() + "\"")
                .body(created);
    }

    @GetMapping("/projects/{projectId}/tasks")
    @Operation(summary = "List tasks in a project with optional status, assigneeId, and custom[key]=value filters")
    public ResponseEntity<Page<TaskResponse>> listTasks(
            @PathVariable UUID projectId,
            @RequestParam(required = false) TaskStatus status,
            @RequestParam(required = false) UUID assigneeId,
            @Parameter(hidden = true) @RequestParam MultiValueMap<String, String> allParams,
            @PageableDefault(size = 20, sort = "createdAt") Pageable pageable) {
        Map<String, String> customFilters = extractCustomFilters(allParams);
        return ResponseEntity.ok(taskService.listTasks(projectId, status, assigneeId, customFilters, pageable));
    }

    @PatchMapping("/tasks/{taskId}")
    @PreAuthorize("hasAnyRole('OWNER', 'ADMIN', 'MEMBER')")
    @Operation(summary = "Partially update a task with optimistic locking via If-Match header or version field")
    public ResponseEntity<TaskResponse> updateTask(
            @PathVariable UUID taskId,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
            @Valid @RequestBody UpdateTaskRequest request) {
        Long ifMatchVersion = parseIfMatch(ifMatch);
        TaskResponse updated = taskService.updateTask(taskId, request, ifMatchVersion);
        return ResponseEntity.ok()
                .eTag("\"" + updated.version() + "\"")
                .body(updated);
    }

    @DeleteMapping("/tasks/{taskId}")
    @PreAuthorize("hasAnyRole('OWNER', 'ADMIN', 'MEMBER')")
    @Operation(summary = "Delete a task (MEMBER can delete only tasks assigned to or created by them)")
    public ResponseEntity<Void> deleteTask(@PathVariable UUID taskId) {
        taskService.deleteTask(taskId);
        return ResponseEntity.noContent().build();
    }

    private Map<String, String> extractCustomFilters(MultiValueMap<String, String> allParams) {
        Map<String, String> custom = new LinkedHashMap<>();
        allParams.forEach((key, values) -> {
            Matcher matcher = CUSTOM_PARAM_PATTERN.matcher(key);
            if (matcher.matches() && values != null && !values.isEmpty()) {
                custom.put(matcher.group(1), values.getFirst());
            }
        });
        return custom;
    }

    private Long parseIfMatch(String ifMatch) {
        if (ifMatch == null || ifMatch.isBlank()) {
            return null;
        }
        String cleaned = ifMatch.trim();
        if (cleaned.startsWith("W/")) {
            cleaned = cleaned.substring(2).trim();
        }
        if (cleaned.startsWith("\"") && cleaned.endsWith("\"") && cleaned.length() >= 2) {
            cleaned = cleaned.substring(1, cleaned.length() - 1);
        }
        try {
            return Long.parseLong(cleaned);
        } catch (NumberFormatException ex) {
            throw new BadRequestException("Invalid If-Match ETag header: expected numeric task version");
        }
    }
}

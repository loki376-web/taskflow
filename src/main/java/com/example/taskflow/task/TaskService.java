package com.example.taskflow.task;

import com.example.taskflow.audit.AuditService;
import com.example.taskflow.common.exception.BadRequestException;
import com.example.taskflow.common.exception.ForbiddenException;
import com.example.taskflow.common.exception.ResourceNotFoundException;
import com.example.taskflow.common.security.AuthenticatedUser;
import com.example.taskflow.common.security.Role;
import com.example.taskflow.common.security.SecurityUtils;
import com.example.taskflow.common.tenant.TenantContext;
import com.example.taskflow.project.CustomFieldSchemaValidator;
import com.example.taskflow.project.CustomFieldType;
import com.example.taskflow.project.Project;
import com.example.taskflow.project.ProjectService;
import com.example.taskflow.tenant.TenantMembershipRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Service
public class TaskService {

    private final TaskRepository taskRepository;
    private final ProjectService projectService;
    private final CustomFieldSchemaValidator schemaValidator;
    private final TenantMembershipRepository membershipRepository;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;

    public TaskService(TaskRepository taskRepository,
                       ProjectService projectService,
                       CustomFieldSchemaValidator schemaValidator,
                       TenantMembershipRepository membershipRepository,
                       AuditService auditService,
                       ObjectMapper objectMapper) {
        this.taskRepository = taskRepository;
        this.projectService = projectService;
        this.schemaValidator = schemaValidator;
        this.membershipRepository = membershipRepository;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public TaskResponse createTask(UUID projectId, CreateTaskRequest request) {
        AuthenticatedUser actor = SecurityUtils.currentUser();
        UUID tenantId = TenantContext.requireTenantId();

        Project project = projectService.getProjectOrThrow(projectId, tenantId);
        validateAssigneeInTenant(request.assigneeId(), tenantId);

        Map<String, Object> customFields = request.customFields() != null
                ? new LinkedHashMap<>(request.customFields())
                : new LinkedHashMap<>();
        schemaValidator.validateValuesAgainstSchema(project.getCustomFieldSchema(), customFields);

        Task saved = taskRepository.save(new Task(
                tenantId,
                projectId,
                request.title().trim(),
                request.description(),
                request.status() != null ? request.status() : TaskStatus.TODO,
                request.assigneeId(),
                actor.userId(),
                customFields
        ));

        auditService.record(
                tenantId,
                actor.userId(),
                "TASK_CREATED",
                "TASK",
                saved.getId(),
                Map.of("projectId", projectId.toString(), "title", saved.getTitle())
        );

        return TaskResponse.from(saved);
    }

    @Transactional(readOnly = true)
    public Page<TaskResponse> listTasks(UUID projectId,
                                        TaskStatus status,
                                        UUID assigneeId,
                                        Map<String, String> customFilters,
                                        Pageable pageable) {
        UUID tenantId = TenantContext.requireTenantId();
        Project project = projectService.getProjectOrThrow(projectId, tenantId);

        String jsonFilter = buildJsonbFilter(project.getCustomFieldSchema(), customFilters);
        return taskRepository
                .findAll(TaskSpecifications.filter(tenantId, projectId, status, assigneeId, jsonFilter), pageable)
                .map(TaskResponse::from);
    }

    @Transactional
    public TaskResponse updateTask(UUID taskId, UpdateTaskRequest request, Long ifMatchVersion) {
        AuthenticatedUser actor = SecurityUtils.currentUser();
        UUID tenantId = TenantContext.requireTenantId();

        Task task = taskRepository.findByIdAndTenantId(taskId, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("Task not found: " + taskId));

        assertCanModifyTask(actor, task);
        assertExpectedVersion(task, ifMatchVersion, request.version());

        if (request.title() != null) {
            String trimmed = request.title().trim();
            if (trimmed.isEmpty()) {
                throw new BadRequestException("Task title must not be blank");
            }
            task.setTitle(trimmed);
        }
        if (request.description() != null) {
            task.setDescription(request.description());
        }
        if (request.status() != null) {
            task.setStatus(request.status());
        }
        if (request.assigneeId() != null) {
            validateAssigneeInTenant(request.assigneeId(), tenantId);
            task.setAssigneeId(request.assigneeId());
        }
        if (request.customFields() != null) {
            Project project = projectService.getProjectOrThrow(task.getProjectId(), tenantId);
            Map<String, String> schema = project.getCustomFieldSchema();
            Map<String, Object> merged = new LinkedHashMap<>(task.getCustomFields());
            request.customFields().forEach((key, value) -> {
                if (value == null && (schema == null || !schema.containsKey(key))) {
                    merged.remove(key);
                } else {
                    merged.put(key, value);
                }
            });
            schemaValidator.validateValuesAgainstSchema(schema, merged);
            task.setCustomFields(merged);
        }

        Task saved = taskRepository.saveAndFlush(task);

        auditService.record(
                tenantId,
                actor.userId(),
                "TASK_UPDATED",
                "TASK",
                saved.getId(),
                Map.of("projectId", saved.getProjectId().toString(), "status", saved.getStatus().name(),
                        "version", saved.getVersion())
        );

        return TaskResponse.from(saved);
    }

    @Transactional
    public void deleteTask(UUID taskId) {
        AuthenticatedUser actor = SecurityUtils.currentUser();
        UUID tenantId = TenantContext.requireTenantId();

        Task task = taskRepository.findByIdAndTenantId(taskId, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("Task not found: " + taskId));

        assertCanModifyTask(actor, task);

        taskRepository.delete(task);

        auditService.record(
                tenantId,
                actor.userId(),
                "TASK_DELETED",
                "TASK",
                taskId,
                Map.of("projectId", task.getProjectId().toString(), "title", task.getTitle())
        );
    }

    private void assertCanModifyTask(AuthenticatedUser actor, Task task) {
        if (actor.role() == Role.OWNER || actor.role() == Role.ADMIN) {
            return;
        }
        if (actor.role() == Role.MEMBER) {
            boolean isCreator = Objects.equals(actor.userId(), task.getCreatedBy());
            boolean isAssignee = Objects.equals(actor.userId(), task.getAssigneeId());
            if (isCreator || isAssignee) {
                return;
            }
            throw new ForbiddenException("Members can only modify or delete tasks assigned to or created by them");
        }
        throw new ForbiddenException("Viewers have read-only access");
    }

    private void assertExpectedVersion(Task task, Long ifMatchVersion, Long bodyVersion) {
        if (ifMatchVersion != null && bodyVersion != null && !ifMatchVersion.equals(bodyVersion)) {
            throw new BadRequestException("If-Match header version does not match request body version");
        }
        Long expected = ifMatchVersion != null ? ifMatchVersion : bodyVersion;
        if (expected != null && !expected.equals(task.getVersion())) {
            throw new ObjectOptimisticLockingFailureException(Task.class, task.getId());
        }
    }

    private void validateAssigneeInTenant(UUID assigneeId, UUID tenantId) {
        if (assigneeId == null) {
            return;
        }
        if (!membershipRepository.existsByTenantIdAndUserId(tenantId, assigneeId)) {
            throw new BadRequestException("Assignee does not belong to the current tenant");
        }
    }

    private String buildJsonbFilter(Map<String, String> schema, Map<String, String> customFilters) {
        if (customFilters == null || customFilters.isEmpty()) {
            return null;
        }
        Map<String, Object> typedFilter = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : customFilters.entrySet()) {
            String key = entry.getKey();
            String rawValue = entry.getValue();
            String schemaTypeName = schema != null ? schema.get(key) : null;
            typedFilter.put(key, coerceFilterValue(key, rawValue, schemaTypeName));
        }
        try {
            return objectMapper.writeValueAsString(typedFilter);
        } catch (JsonProcessingException ex) {
            throw new BadRequestException("Unable to serialize custom field filters");
        }
    }

    private Object coerceFilterValue(String key, String rawValue, String schemaTypeName) {
        if (schemaTypeName == null) {
            return rawValue;
        }
        CustomFieldType type = CustomFieldType.fromString(schemaTypeName).orElse(CustomFieldType.STRING);
        return switch (type) {
            case BOOLEAN -> {
                if ("true".equalsIgnoreCase(rawValue)) {
                    yield Boolean.TRUE;
                }
                if ("false".equalsIgnoreCase(rawValue)) {
                    yield Boolean.FALSE;
                }
                throw new BadRequestException("Custom filter '" + key + "' must be 'true' or 'false'");
            }
            case NUMBER -> {
                try {
                    yield new BigDecimal(rawValue);
                } catch (NumberFormatException ex) {
                    throw new BadRequestException("Custom filter '" + key + "' must be a valid number");
                }
            }
            case STRING, DATE -> rawValue;
        };
    }
}

package com.example.taskflow.project;

import com.example.taskflow.audit.AuditService;
import com.example.taskflow.common.exception.ResourceNotFoundException;
import com.example.taskflow.common.security.AuthenticatedUser;
import com.example.taskflow.common.security.SecurityUtils;
import com.example.taskflow.common.tenant.TenantContext;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.UUID;

@Service
public class ProjectService {

    private final ProjectRepository projectRepository;
    private final CustomFieldSchemaValidator schemaValidator;
    private final AuditService auditService;

    public ProjectService(ProjectRepository projectRepository,
                          CustomFieldSchemaValidator schemaValidator,
                          AuditService auditService) {
        this.projectRepository = projectRepository;
        this.schemaValidator = schemaValidator;
        this.auditService = auditService;
    }

    @Transactional
    public ProjectResponse createProject(CreateProjectRequest request) {
        AuthenticatedUser actor = SecurityUtils.currentUser();
        UUID tenantId = TenantContext.requireTenantId();

        Map<String, String> normalizedSchema = schemaValidator.validateAndNormalizeSchema(request.customFieldSchema());

        Project saved = projectRepository.save(new Project(
                tenantId,
                request.name().trim(),
                request.description(),
                normalizedSchema,
                actor.userId()
        ));

        auditService.record(
                tenantId,
                actor.userId(),
                "PROJECT_CREATED",
                "PROJECT",
                saved.getId(),
                Map.of("name", saved.getName(), "schemaFields", normalizedSchema.keySet())
        );

        return ProjectResponse.from(saved);
    }

    @Transactional(readOnly = true)
    public Page<ProjectResponse> listProjects(Pageable pageable) {
        UUID tenantId = TenantContext.requireTenantId();
        return projectRepository.findAllByTenantId(tenantId, pageable)
                .map(ProjectResponse::from);
    }

    @Transactional
    public ProjectResponse updateSchema(UUID projectId, UpdateProjectSchemaRequest request) {
        AuthenticatedUser actor = SecurityUtils.currentUser();
        UUID tenantId = TenantContext.requireTenantId();

        Project project = getProjectOrThrow(projectId, tenantId);
        Map<String, String> normalizedSchema = schemaValidator.validateAndNormalizeSchema(request.customFieldSchema());
        project.setCustomFieldSchema(normalizedSchema);
        Project saved = projectRepository.save(project);

        auditService.record(
                tenantId,
                actor.userId(),
                "PROJECT_SCHEMA_UPDATED",
                "PROJECT",
                saved.getId(),
                Map.of("schema", normalizedSchema)
        );

        return ProjectResponse.from(saved);
    }

    @Transactional(readOnly = true)
    public Project getProjectOrThrow(UUID projectId, UUID tenantId) {
        return projectRepository.findByIdAndTenantId(projectId, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("Project not found: " + projectId));
    }
}

package com.example.taskflow.task;

import com.example.taskflow.audit.AuditService;
import com.example.taskflow.common.exception.ForbiddenException;
import com.example.taskflow.common.exception.ResourceNotFoundException;
import com.example.taskflow.common.security.AuthenticatedUser;
import com.example.taskflow.common.security.Role;
import com.example.taskflow.common.tenant.TenantContext;
import com.example.taskflow.project.CustomFieldSchemaValidator;
import com.example.taskflow.project.ProjectService;
import com.example.taskflow.tenant.TenantMembershipRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TaskServiceTest {

    @Mock
    private TaskRepository taskRepository;
    @Mock
    private ProjectService projectService;
    @Mock
    private TenantMembershipRepository membershipRepository;
    @Mock
    private AuditService auditService;

    private TaskService taskService;
    private UUID tenantA;
    private UUID memberId;

    @BeforeEach
    void setUp() {
        taskService = new TaskService(
                taskRepository,
                projectService,
                new CustomFieldSchemaValidator(),
                membershipRepository,
                auditService,
                new ObjectMapper()
        );
        tenantA = UUID.randomUUID();
        memberId = UUID.randomUUID();
        authenticate(new AuthenticatedUser(memberId, tenantA, "member@acme.test", Role.MEMBER));
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    void updateTask_whenTaskBelongsToAnotherTenant_returnsNotFound() {
        UUID foreignTaskId = UUID.randomUUID();
        when(taskRepository.findByIdAndTenantId(foreignTaskId, tenantA)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> taskService.updateTask(
                foreignTaskId,
                new UpdateTaskRequest("Hacked", null, null, null, null, 0L),
                null
        )).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void deleteTask_whenMemberIsNeitherCreatorNorAssignee_isForbidden() {
        UUID taskId = UUID.randomUUID();
        Task othersTask = new Task(
                tenantA, UUID.randomUUID(), "Other", null, TaskStatus.TODO,
                UUID.randomUUID(), UUID.randomUUID(), Map.of()
        );
        when(taskRepository.findByIdAndTenantId(taskId, tenantA)).thenReturn(Optional.of(othersTask));

        assertThatThrownBy(() -> taskService.deleteTask(taskId))
                .isInstanceOf(ForbiddenException.class);
    }

    @Test
    void updateTask_whenVersionMismatch_throwsOptimisticLockFailure() {
        UUID taskId = UUID.randomUUID();
        Task ownedTask = new Task(
                tenantA, UUID.randomUUID(), "Mine", null, TaskStatus.TODO,
                memberId, memberId, Map.of()
        );
        when(taskRepository.findByIdAndTenantId(taskId, tenantA)).thenReturn(Optional.of(ownedTask));

        assertThatThrownBy(() -> taskService.updateTask(
                taskId,
                new UpdateTaskRequest("Updated", null, null, null, null, 5L),
                null
        )).isInstanceOf(ObjectOptimisticLockingFailureException.class);
    }

    private void authenticate(AuthenticatedUser user) {
        TenantContext.setTenantId(user.tenantId());
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.authorities()));
    }
}

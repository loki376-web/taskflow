package com.example.taskflow.tenant;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/tenants")
@Tag(name = "Tenants & Members", description = "Tenant metadata and RBAC membership management")
public class TenantController {

    private final TenantService tenantService;

    public TenantController(TenantService tenantService) {
        this.tenantService = tenantService;
    }

    @GetMapping("/current")
    @Operation(summary = "Get current tenant details")
    public ResponseEntity<TenantResponse> getCurrentTenant() {
        return ResponseEntity.ok(tenantService.getCurrentTenant());
    }

    @DeleteMapping("/current")
    @PreAuthorize("hasRole('OWNER')")
    @Operation(summary = "Delete current tenant (OWNER only)")
    public ResponseEntity<Void> deleteCurrentTenant() {
        tenantService.deleteCurrentTenant();
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/members")
    @PreAuthorize("hasAnyRole('OWNER', 'ADMIN')")
    @Operation(summary = "Add an existing registered user to the current tenant (OWNER/ADMIN)")
    public ResponseEntity<MemberResponse> addMember(@Valid @RequestBody AddMemberRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(tenantService.addMember(request));
    }

    @PatchMapping("/members/{userId}/role")
    @PreAuthorize("hasRole('OWNER')")
    @Operation(summary = "Update a member's role in the current tenant (OWNER only)")
    public ResponseEntity<MemberResponse> updateMemberRole(@PathVariable UUID userId,
                                                           @Valid @RequestBody UpdateMemberRoleRequest request) {
        return ResponseEntity.ok(tenantService.updateMemberRole(userId, request));
    }
}

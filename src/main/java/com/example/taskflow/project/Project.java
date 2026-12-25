package com.example.taskflow.project;

import com.example.taskflow.common.tenant.TenantHibernateFilterAspect;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@Entity
@Table(name = "projects")
@Filter(name = TenantHibernateFilterAspect.TENANT_FILTER_NAME, condition = "tenant_id = :tenantId")
public class Project {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(nullable = false)
    private String name;

    @Column(columnDefinition = "text")
    private String description;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "custom_field_schema", columnDefinition = "jsonb", nullable = false)
    private Map<String, String> customFieldSchema = new LinkedHashMap<>();

    @Column(name = "created_by")
    private UUID createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected Project() {
    }

    public Project(UUID tenantId,
                   String name,
                   String description,
                   Map<String, String> customFieldSchema,
                   UUID createdBy) {
        this.tenantId = tenantId;
        this.name = name;
        this.description = description;
        this.customFieldSchema = customFieldSchema != null
                ? new LinkedHashMap<>(customFieldSchema)
                : new LinkedHashMap<>();
        this.createdBy = createdBy;
    }

    @PrePersist
    void onCreate() {
        if (this.createdAt == null) {
            this.createdAt = Instant.now();
        }
        if (this.customFieldSchema == null) {
            this.customFieldSchema = new LinkedHashMap<>();
        }
    }

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public Map<String, String> getCustomFieldSchema() {
        return customFieldSchema;
    }

    public void setCustomFieldSchema(Map<String, String> customFieldSchema) {
        this.customFieldSchema = customFieldSchema != null
                ? new LinkedHashMap<>(customFieldSchema)
                : new LinkedHashMap<>();
    }

    public UUID getCreatedBy() {
        return createdBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}

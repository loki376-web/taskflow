-- =============================================================================
-- Flyway V1 Migration: Multi-Tenant Task & Project Management Schema
-- Target: PostgreSQL 16+
-- =============================================================================

-- 1. Tenants
CREATE TABLE tenants (
    id         UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    name       VARCHAR(255) NOT NULL,
    slug       VARCHAR(100) NOT NULL,
    created_at TIMESTAMPTZ  NOT NULL DEFAULT NOW(),

    CONSTRAINT uq_tenants_slug UNIQUE (slug)
);

-- 2. Users (global identity; can belong to multiple tenants)
CREATE TABLE users (
    id            UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    email         VARCHAR(255) NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    full_name     VARCHAR(255) NOT NULL,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT NOW(),

    CONSTRAINT uq_users_email UNIQUE (email)
);

-- 3. Tenant Memberships (RBAC per tenant)
CREATE TABLE tenant_memberships (
    id         UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id  UUID        NOT NULL,
    user_id    UUID        NOT NULL,
    role       VARCHAR(20) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CONSTRAINT fk_tenant_memberships_tenant
        FOREIGN KEY (tenant_id) REFERENCES tenants (id) ON DELETE CASCADE,
    CONSTRAINT fk_tenant_memberships_user
        FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT uq_tenant_memberships_tenant_user
        UNIQUE (tenant_id, user_id),
    CONSTRAINT chk_tenant_memberships_role
        CHECK (role IN ('OWNER', 'ADMIN', 'MEMBER', 'VIEWER'))
);

CREATE INDEX idx_tenant_memberships_tenant_id ON tenant_memberships (tenant_id);
CREATE INDEX idx_tenant_memberships_user_id   ON tenant_memberships (user_id);

-- 4. Projects (tenant-scoped, holds dynamic JSONB custom field schema)
CREATE TABLE projects (
    id                  UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id           UUID         NOT NULL,
    name                VARCHAR(255) NOT NULL,
    description         TEXT,
    custom_field_schema JSONB        NOT NULL DEFAULT '{}'::jsonb,
    created_by          UUID,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT NOW(),

    CONSTRAINT fk_projects_tenant
        FOREIGN KEY (tenant_id) REFERENCES tenants (id) ON DELETE CASCADE,
    CONSTRAINT fk_projects_created_by
        FOREIGN KEY (created_by) REFERENCES users (id) ON DELETE SET NULL,
    -- Enables composite FK from tasks to enforce same-tenant integrity at DB level
    CONSTRAINT uq_projects_tenant_id_id
        UNIQUE (tenant_id, id),
    CONSTRAINT chk_projects_custom_field_schema_object
        CHECK (jsonb_typeof(custom_field_schema) = 'object')
);

CREATE INDEX idx_projects_tenant_id ON projects (tenant_id);

-- 5. Tasks (tenant-scoped, JSONB custom fields with GIN index, optimistic locking)
CREATE TABLE tasks (
    id            UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id     UUID         NOT NULL,
    project_id    UUID         NOT NULL,
    title         VARCHAR(255) NOT NULL,
    description   TEXT,
    status        VARCHAR(20)  NOT NULL DEFAULT 'TODO',
    assignee_id   UUID,
    created_by    UUID,
    custom_fields JSONB        NOT NULL DEFAULT '{}'::jsonb,
    version       BIGINT       NOT NULL DEFAULT 0,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT NOW(),

    CONSTRAINT fk_tasks_tenant
        FOREIGN KEY (tenant_id) REFERENCES tenants (id) ON DELETE CASCADE,
    CONSTRAINT fk_tasks_project
        FOREIGN KEY (project_id) REFERENCES projects (id) ON DELETE CASCADE,
    -- Guarantees a task cannot reference a project belonging to another tenant
    CONSTRAINT fk_tasks_tenant_project
        FOREIGN KEY (tenant_id, project_id) REFERENCES projects (tenant_id, id) ON DELETE CASCADE,
    CONSTRAINT fk_tasks_assignee
        FOREIGN KEY (assignee_id) REFERENCES users (id) ON DELETE SET NULL,
    CONSTRAINT fk_tasks_created_by
        FOREIGN KEY (created_by) REFERENCES users (id) ON DELETE SET NULL,
    CONSTRAINT chk_tasks_status
        CHECK (status IN ('TODO', 'IN_PROGRESS', 'IN_REVIEW', 'DONE')),
    CONSTRAINT chk_tasks_custom_fields_object
        CHECK (jsonb_typeof(custom_fields) = 'object')
);

CREATE INDEX idx_tasks_tenant_project      ON tasks (tenant_id, project_id);
CREATE INDEX idx_tasks_tenant_status       ON tasks (tenant_id, status);
CREATE INDEX idx_tasks_tenant_assignee     ON tasks (tenant_id, assignee_id);
CREATE INDEX idx_tasks_custom_fields_gin   ON tasks USING GIN (custom_fields);

-- 6. Audit Logs (intentionally no FK on tenant_id so audit history survives tenant deletion)
CREATE TABLE audit_logs (
    id          UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id   UUID         NOT NULL,
    actor_id    UUID         NOT NULL,
    action      VARCHAR(100) NOT NULL,
    entity_type VARCHAR(100) NOT NULL,
    entity_id   UUID         NOT NULL,
    metadata    JSONB        NOT NULL DEFAULT '{}'::jsonb,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_audit_logs_tenant_created_at ON audit_logs (tenant_id, created_at DESC);
CREATE INDEX idx_audit_logs_tenant_entity     ON audit_logs (tenant_id, entity_type, entity_id);

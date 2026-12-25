# Taskflow — Multi-Tenant Task & Project Management API

A production-grade, multi-tenant RESTful backend service built with **Java 21**, **Spring Boot 3.4**, **PostgreSQL 16** (`UUID` PKs, `JSONB`, GIN indexes, Flyway), and **Redis 7** (refresh token family store & rate limiting).

---

## Key Engineering Highlights

- **Strict Multi-Tenant Isolation (Defense-in-Depth):**
  Every tenant-scoped table carries an indexed `tenant_id UUID NOT NULL` column. `tasks` adds a composite foreign key `(tenant_id, project_id) -> projects(tenant_id, id)` so cross-tenant parent attachment is rejected at the database level. At runtime, `JwtAuthenticationFilter` populates `TenantContext` (`ThreadLocal<UUID>`, always cleared in `finally`), `TenantHibernateFilterAspect` activates Hibernate `@Filter("tenantFilter")`, and every repository query includes an explicit `tenantId` predicate.
- **Dynamic Custom Fields via PostgreSQL `JSONB`:**
  Projects define a typed `custom_field_schema` (`string`, `number`, `boolean`, `date`). Tasks store values in a `custom_fields` `JSONB` column validated on create and partial update, returning RFC 7807 `ProblemDetail` payloads with field-level `errors` maps. Dynamic filtering (`?custom[is_billable]=true`) compiles to PostgreSQL's `@>` containment operator via a custom Hibernate `FunctionContributor`, utilizing the GIN index (`idx_tasks_custom_fields_gin`).
- **JWT Access Tokens + Refresh Token Reuse Detection:**
  Short-lived HS256 access JWTs (15 min) carry `sub` (`userId`), `tenantId`, `role`, and `email`. Long-lived opaque 256-bit refresh tokens (7 days) are stored only as SHA-256 digests in Redis with family tracking. Rotation runs atomically inside a Redis Lua script; replaying a previously rotated token immediately revokes the entire token family (`401 REFRESH_TOKEN_REUSE_DETECTED`).
- **Optimistic Locking (`@Version` + HTTP `ETag` / `If-Match`):**
  Concurrent `PATCH /api/v1/tasks/{taskId}` updates check both the `If-Match` header and body `version` against Hibernate `@Version`. Stale or conflicting writes fail cleanly with `409 Conflict` (`OPTIMISTIC_LOCK_CONFLICT` `ProblemDetail`).
- **Fine-Grained RBAC & Audit Trail:**
  Per-tenant roles (`OWNER`, `ADMIN`, `MEMBER`, `VIEWER`) are enforced via `@PreAuthorize` and service-layer ownership checks. All significant mutations are recorded in `audit_logs` (with no FK on `tenant_id` so audit history survives tenant deletion).

---

## Architecture Diagram

```mermaid
flowchart LR
    Client["REST Client / Swagger UI"] --> RateLimit["RateLimitFilter (Redis)"]
    RateLimit --> JwtFilter["JwtAuthenticationFilter"]
    JwtFilter -->|"Validates JWT & sets TenantContext"| Security["Spring Security RBAC"]
    Security --> Controllers["Feature Controllers\n(auth, tenant, project, task)"]
    Controllers --> Services["Domain Services\n(Optimistic Lock, JSONB Validator, Audit)"]
    Services --> Aspect["TenantHibernateFilterAspect\n(enables tenantFilter)"]
    Aspect --> Repos["JPA Repositories\n(explicit tenantId predicates)"]
    Repos --> Postgres[("PostgreSQL 16\nShared DB / Shared Schema\nUUID + JSONB + GIN")]
    Services --> Redis[("Redis 7\nRefresh Token Families\nSHA-256 + Lua Rotation")]
```

## Database Schema (ER Diagram)

```mermaid
erDiagram
    TENANTS ||--o{ TENANT_MEMBERSHIPS : has
    USERS ||--o{ TENANT_MEMBERSHIPS : holds
    TENANTS ||--o{ PROJECTS : owns
    TENANTS ||--o{ TASKS : scopes
    PROJECTS ||--o{ TASKS : contains
    USERS ||--o{ PROJECTS : creates
    USERS ||--o{ TASKS : assigned_or_creates

    TENANTS {
        uuid id PK
        varchar name
        varchar slug UK
        timestamptz created_at
    }
    USERS {
        uuid id PK
        varchar email UK
        varchar password_hash
        varchar full_name
        timestamptz created_at
    }
    TENANT_MEMBERSHIPS {
        uuid id PK
        uuid tenant_id FK
        uuid user_id FK
        varchar role "OWNER|ADMIN|MEMBER|VIEWER"
        timestamptz created_at
    }
    PROJECTS {
        uuid id PK
        uuid tenant_id FK
        varchar name
        text description
        jsonb custom_field_schema
        uuid created_by FK
        timestamptz created_at
    }
    TASKS {
        uuid id PK
        uuid tenant_id FK
        uuid project_id FK
        varchar title
        text description
        varchar status "TODO|IN_PROGRESS|IN_REVIEW|DONE"
        uuid assignee_id FK
        uuid created_by FK
        jsonb custom_fields "GIN indexed"
        bigint version "optimistic lock"
        timestamptz created_at
        timestamptz updated_at
    }
    AUDIT_LOGS {
        uuid id PK
        uuid tenant_id "indexed, no FK"
        uuid actor_id
        varchar action
        varchar entity_type
        uuid entity_id
        jsonb metadata
        timestamptz created_at
    }
```

---

## Trade-offs & Design Decisions

### 1. Shared-Database / Shared-Schema Multi-Tenancy
| Approach | Pros | Cons |
|---|---|---|
| **Shared DB, Shared Schema (Chosen)** | Lowest infrastructure cost, instant tenant onboarding, single Flyway migration path, simple connection pooling | Requires disciplined isolation at every query layer (mitigated by `TenantHibernateFilterAspect` + explicit `tenantId` predicates + composite FK `(tenant_id, project_id)`) |
| Schema-per-Tenant | Stronger logical boundary, simpler per-tenant backups | Migrations scale linearly with tenant count; Hibernate/Hikari overhead grows quickly past hundreds of tenants |
| Database-per-Tenant | Physical isolation, easy data residency | Highest operational cost and provisioning latency |

### 2. PostgreSQL `JSONB` vs EAV (Entity-Attribute-Value) Tables
- **Why `JSONB`:** In an EAV design, reading or filtering tasks by multiple custom attributes requires expensive self-joins and weak string-typed value columns. With PostgreSQL `JSONB`, custom attributes live inline with the task row (no extra joins), preserve native JSON types (`boolean`, `number`, `string`), and support dynamic containment queries (`@>`).
- **Trade-off:** Schema rigidity is shifted to the application layer via `CustomFieldSchemaValidator`, and existing tasks are not automatically rewritten when a project schema changes (partial updates validate the merged object against the current schema).

### 3. How GIN Indexing Works on `custom_fields`
- `V1__init_schema.sql` creates `CREATE INDEX idx_tasks_custom_fields_gin ON tasks USING GIN (custom_fields);` (default `jsonb_ops` operator class, supporting containment `@>` as well as key-existence operators `?`, `?&`, `?|`).
- PostgreSQL's planner uses a GIN index for the `@>` **operator**, not for the standalone `jsonb_contains()` function. `PostgresJsonbFunctionContributor` registers a pattern translating `jsonb_contains_op(?1, ?2)` to `(?1 @> CAST(?2 AS jsonb))` so JPA `Specification` queries compile to index-friendly SQL.
- Verified with `EXPLAIN` (`SET LOCAL enable_seqscan = off`):
  ```text
  Bitmap Index Scan on idx_tasks_custom_fields_gin
    Index Cond: (custom_fields @> '{"is_billable": true}'::jsonb)
  ```
- **HTTP detail:** Tomcat 10.1 rejects unencoded `[` and `]` in query strings by default; `server.tomcat.relaxed-query-chars: "[,]"` in `application.yml` allows both `?custom[is_billable]=true` and URL-encoded `?custom%5Bis_billable%5D=true`.

### 4. Redis Refresh Token Families with Atomic Lua Rotation
- Storing opaque tokens as SHA-256 digests ensures a Redis snapshot never leaks live bearer credentials.
- Executing check-and-mark-used inside a single Redis Lua script eliminates race conditions when two concurrent requests present the same refresh token: the winner flips `"used":false` to `"used":true` (with `KEEPTTL`), and the second caller immediately triggers family-wide revocation.
- **Trade-off:** Redis becomes a hard dependency for refresh/logout (rate limiting fails open on transient Redis errors to preserve availability).

### 5. Optimistic Locking (`@Version` + `If-Match`)
- Preferred over `SELECT ... FOR UPDATE` because task edits are human-paced and low-contention. Optimistic locking avoids holding row locks across HTTP requests while guaranteeing lost-update protection (`409 Conflict`).

---

## RBAC Matrix (per Tenant)
| Capability | OWNER | ADMIN | MEMBER | VIEWER |
|---|:-:|:-:|:-:|:-:|
| View tenant, projects, tasks | Yes | Yes | Yes | Yes |
| Create/update projects & schemas | Yes | Yes | — | — |
| Add members (`ADMIN` cannot grant `OWNER`) | Yes | Yes | — | — |
| Update member roles | Yes | — | — | — |
| Delete current tenant | Yes | — | — | — |
| Create tasks | Yes | Yes | Yes | — |
| Update/delete own or assigned tasks | Yes | Yes | Yes | — |
| Update/delete any task in tenant | Yes | Yes | — | — |

---

## Package Structure
```text
src/main/java/com/example/taskflow/
├── auth/       # Registration, login, switch-tenant, refresh rotation, logout
├── tenant/     # Tenant, User, TenantMembership entities & RBAC endpoints
├── project/    # Project entity, JSONB schema validator & endpoints
├── task/       # Task entity, JSONB Specifications, optimistic locking & endpoints
├── audit/      # Tenant-scoped audit logs (no FK on tenant_id)
└── common/
    ├── config/     # OpenAPI, PostgresJsonbFunctionContributor
    ├── exception/  # Domain exceptions & RFC 7807 GlobalExceptionHandler
    ├── security/   # JWT, RBAC, RateLimitFilter, Spring Security config
    └── tenant/     # TenantContext & TenantHibernateFilterAspect
```

---

## Quickstart

### Run the Full Stack with Docker Compose
```bash
git clone https://github.com/loki376-web/taskflow.git
cd taskflow
docker compose up -d --build
```
Verify services:
- **API Health:** `http://localhost:8080/actuator/health` (`{"status":"UP"}`)
- **Swagger UI:** `http://localhost:8080/swagger-ui.html`
- **OpenAPI Spec:** `http://localhost:8080/v3/api-docs`

Flyway automatically applies `src/main/resources/db/migration/V1__init_schema.sql` on startup.

### Run Unit & Testcontainers Integration Tests
Requires Docker running. Includes:
- `CrossTenantIsolationIntegrationTest` — proves Tenant A cannot read, modify, or delete Tenant B's projects/tasks
- `JsonbSchemaValidationIntegrationTest` — proves schema type checks (`400 ProblemDetail`) and JSONB `@>` filtering
- `RefreshTokenRotationIntegrationTest` — proves rotation and full-family revocation on token reuse
- `OptimisticLockingIntegrationTest` — fires two concurrent `PATCH` threads with `version: 0` (`200` + `409`)

```bash
mvn test
```
*(On macOS Docker Desktop with Docker Engine 29+, pass `DOCKER_HOST="unix://$HOME/.docker/run/docker.sock" mvn -Dapi.version=1.44 test`.)*

---

## Full Lifecycle `curl` Examples

### 1. Register User & Initial Tenant (`OWNER`)
```bash
curl -s -X POST http://localhost:8080/api/v1/auth/register \
  -H "Content-Type: application/json" \
  -d '{
    "email": "alice@acme.io",
    "password": "Str0ngPassword!1",
    "fullName": "Alice Owner",
    "tenantName": "Acme Corp",
    "tenantSlug": "acme-corp"
  }' | jq .
```

### 2. Login & Export Tokens
```bash
AUTH=$(curl -s -X POST http://localhost:8080/api/v1/auth/login \
  -H "Content-Type: application/json" \
  -d '{"email": "alice@acme.io", "password": "Str0ngPassword!1"}')
export TOKEN=$(echo "$AUTH" | jq -r .accessToken)
export REFRESH=$(echo "$AUTH" | jq -r .refreshToken)
```

### 3. Add a Member & Update Role
```bash
curl -s -X POST http://localhost:8080/api/v1/tenants/members \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"email": "bob@acme.io", "role": "MEMBER"}' | jq .

curl -s -X PATCH "http://localhost:8080/api/v1/tenants/members/<bobUserId>/role" \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"role": "ADMIN"}' | jq .
```

### 4. Create a Project with a Dynamic Custom Field Schema
```bash
export PROJECT_ID=$(curl -s -X POST http://localhost:8080/api/v1/projects \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -d '{
    "name": "Q1 Platform Launch",
    "description": "Core multi-tenant launch milestones",
    "customFieldSchema": {
      "priority_score": "number",
      "client_email": "string",
      "is_billable": "boolean",
      "target_date": "date"
    }
  }' | jq -r .id)
```

### 5. Create Task — Invalid Schema (`400 ProblemDetail`) vs Valid (`201` + `ETag`)
```bash
# Rejected with field-level errors map
curl -i -X POST "http://localhost:8080/api/v1/projects/$PROJECT_ID/tasks" \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"title": "Bad Task", "customFields": {"priority_score": "high", "unknown": true}}'

# Accepted with ETag: "0"
export TASK_ID=$(curl -s -X POST "http://localhost:8080/api/v1/projects/$PROJECT_ID/tasks" \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -d '{
    "title": "Configure production alerts",
    "status": "IN_PROGRESS",
    "customFields": {
      "priority_score": 9,
      "client_email": "ops@acme.io",
      "is_billable": true,
      "target_date": "2027-02-01"
    }
  }' | jq -r .id)
```

### 6. Filter Tasks by Status & Dynamic JSONB Key-Value Pairs
```bash
curl -s -g "http://localhost:8080/api/v1/projects/$PROJECT_ID/tasks?status=IN_PROGRESS&custom[is_billable]=true&custom[priority_score]=9" \
  -H "Authorization: Bearer $TOKEN" | jq .
```

### 7. Partial Update with Optimistic Locking (`If-Match`)
```bash
# Stale ETag -> 409 Conflict (OPTIMISTIC_LOCK_CONFLICT)
curl -i -X PATCH "http://localhost:8080/api/v1/tasks/$TASK_ID" \
  -H "Authorization: Bearer $TOKEN" \
  -H 'If-Match: "99"' \
  -H "Content-Type: application/json" \
  -d '{"status": "DONE"}'

# Current ETag -> 200 OK (ETag: "1")
curl -i -X PATCH "http://localhost:8080/api/v1/tasks/$TASK_ID" \
  -H "Authorization: Bearer $TOKEN" \
  -H 'If-Match: "0"' \
  -H "Content-Type: application/json" \
  -d '{"status": "DONE", "customFields": {"priority_score": 10}}'
```

### 8. Delete Task, Rotate Refresh Token, Switch Tenant & Logout
```bash
# Delete task -> 204 No Content
curl -i -X DELETE "http://localhost:8080/api/v1/tasks/$TASK_ID" \
  -H "Authorization: Bearer $TOKEN"

# Rotate refresh token (replaying the old token revokes the entire family!)
curl -s -X POST http://localhost:8080/api/v1/auth/refresh \
  -H "Content-Type: application/json" \
  -d "{\"refreshToken\": \"$REFRESH\"}" | jq .

# Switch active tenant
curl -s -X POST http://localhost:8080/api/v1/auth/switch-tenant \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"tenantId": "<otherTenantId>"}' | jq .

# Logout (revokes entire refresh token family in Redis)
curl -i -X POST http://localhost:8080/api/v1/auth/logout \
  -H "Content-Type: application/json" \
  -d "{\"refreshToken\": \"$REFRESH\"}"
```

---

## Environment Variables
| Variable | Default | Description |
|---|---|---|
| `SPRING_DATASOURCE_URL` | `jdbc:postgresql://localhost:5432/taskflow` | PostgreSQL JDBC URL |
| `SPRING_DATASOURCE_USERNAME` | `taskflow` | Database username |
| `SPRING_DATASOURCE_PASSWORD` | `taskflow_secret` | Database password |
| `SPRING_DATA_REDIS_HOST` | `localhost` | Redis host |
| `SPRING_DATA_REDIS_PORT` | `6379` | Redis port |
| `APP_JWT_SECRET` | dev placeholder | Base64 or raw secret (>= 256 bits) — **override in production** |
| `APP_JWT_ACCESS_EXPIRATION_SECONDS` | `900` | Access JWT TTL (15m) |
| `APP_JWT_REFRESH_EXPIRATION_SECONDS` | `604800` | Refresh token TTL (7d) |
| `APP_RATE_LIMIT_ENABLED` | `true` | Toggle Redis fixed-window rate limiting |
| `APP_RATE_LIMIT_AUTH_RPM` | `30` | Auth endpoint requests per minute per IP |
| `APP_RATE_LIMIT_API_RPM` | `120` | API requests per minute per tenant |
| `APP_CORS_ALLOWED_ORIGINS` | `http://localhost:3000,http://localhost:5173` | Comma-separated allowed CORS origins |

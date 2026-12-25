# Taskflow — Multi-Tenant Task & Project Management API

A production-grade, multi-tenant RESTful backend built with **Java 21**, **Spring Boot 3.4**, **PostgreSQL 16** (UUID PKs, JSONB custom fields, GIN index, Flyway), and **Redis 7** (refresh token family store with reuse detection & rate limiting).

## Architecture Overview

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

### Multi-Tenancy & Security Safeguards
- **Defense-in-Depth Isolation:** Every tenant-scoped table has a `tenant_id UUID NOT NULL` indexed column. `tasks` also carries a composite FK `(tenant_id, project_id) -> projects(tenant_id, id)` guaranteeing cross-tenant integrity at the database level. At runtime, `JwtAuthenticationFilter` binds `TenantContext` (`ThreadLocal<UUID>`), `TenantHibernateFilterAspect` activates Hibernate `@Filter("tenantFilter")` on repository calls, and every repository query explicitly filters by `tenantId`.
- **Stateless Access JWTs (15 min):** HS256-signed tokens carrying `sub` (`userId`), `tenantId`, `role`, and `email`.
- **Refresh Token Rotation (7 days):** Opaque 256-bit CSPRNG tokens stored only as SHA-256 hashes in Redis with family tracking. Rotation executes atomically via a Redis Lua script; replaying an already-used token immediately revokes the entire token family.
- **RFC 7807 `ProblemDetail` Errors:** Global `@RestControllerAdvice` and Security handlers emit standardized error payloads with `errorCode`, `timestamp`, and field-level `errors` maps.
- **Dynamic Custom Fields:** Project schemas (`string`, `number`, `boolean`, `date`) are validated against task `custom_fields` JSONB payloads on create and partial update. Queries use PostgreSQL's `@>` containment operator via a registered Hibernate function (`jsonb_contains_op`) so the GIN index (`idx_tasks_custom_fields_gin`) is utilized.

### RBAC Matrix (per Tenant)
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

## Package Structure (Package-by-Feature)
```text
src/main/java/com/example/taskflow/
├── auth/       # Registration, login, switch-tenant, refresh rotation, logout
├── tenant/     # Tenant, User, TenantMembership entities & RBAC endpoints
├── project/    # Project entity, JSONB custom field schema validation & endpoints
├── task/       # Task entity, JSONB Specifications, optimistic locking & endpoints
├── audit/      # Tenant-scoped audit logs (survive tenant deletion)
└── common/
    ├── config/     # OpenAPI, PostgreSQL JSONB FunctionContributor
    ├── exception/  # Domain exceptions & RFC 7807 GlobalExceptionHandler
    ├── security/   # JWT, RBAC, RateLimitFilter, Spring Security config
    └── tenant/     # TenantContext & TenantHibernateFilterAspect
```

## Quick Start

### 1. Run with Docker Compose (Recommended)
```bash
cd taskflow
docker compose up -d --build
```
Verify services:
- API Health: `http://localhost:8080/actuator/health`
- Swagger UI: `http://localhost:8080/swagger-ui.html`
- OpenAPI JSON: `http://localhost:8080/v3/api-docs`

Flyway automatically runs `src/main/resources/db/migration/V1__init_schema.sql` on startup.

### 2. Run Locally (with Postgres 16 + Redis 7 running)
```bash
docker compose up -d postgres redis
mvn spring-boot:run
```

### 3. Run Tests
Unit tests run without Docker. Integration tests (`CrossTenantIsolationIntegrationTest`, `JsonbSchemaValidationIntegrationTest`, `RefreshTokenRotationIntegrationTest`) use Testcontainers and automatically skip if Docker is unavailable (`@Testcontainers(disabledWithoutDocker = true)`):
```bash
mvn test
```

## Environment Variables
| Variable | Default | Description |
|---|---|---|
| `SPRING_DATASOURCE_URL` | `jdbc:postgresql://localhost:5432/taskflow` | PostgreSQL JDBC URL |
| `SPRING_DATASOURCE_USERNAME` | `taskflow` | DB username |
| `SPRING_DATASOURCE_PASSWORD` | `taskflow_secret` | DB password |
| `SPRING_DATA_REDIS_HOST` | `localhost` | Redis host |
| `SPRING_DATA_REDIS_PORT` | `6379` | Redis port |
| `APP_JWT_SECRET` | dev placeholder | Base64 or raw secret (>= 256 bits) — **override in production** |
| `APP_JWT_ACCESS_EXPIRATION_SECONDS` | `900` | Access JWT TTL (15m) |
| `APP_JWT_REFRESH_EXPIRATION_SECONDS` | `604800` | Refresh token TTL (7d) |
| `APP_RATE_LIMIT_ENABLED` | `true` | Enable Redis fixed-window rate limiting |

## API Walkthrough (`curl`)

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

### 2. Create a Project with a Dynamic Custom Field Schema
```bash
export TOKEN="<accessToken>"
curl -s -X POST http://localhost:8080/api/v1/projects \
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
  }' | jq .
```

### 3. Create a Task with Validated `custom_fields`
```bash
export PROJECT_ID="<projectId>"
curl -i -X POST "http://localhost:8080/api/v1/projects/$PROJECT_ID/tasks" \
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
  }'
```

### 4. Filter Tasks by Dynamic JSONB Key-Value Pairs
```bash
curl -s "http://localhost:8080/api/v1/projects/$PROJECT_ID/tasks?status=IN_PROGRESS&custom\[is_billable\]=true&custom\[priority_score\]=9" \
  -H "Authorization: Bearer $TOKEN" | jq .
```

### 5. Partial Update with Optimistic Locking (`If-Match` / `version`)
```bash
export TASK_ID="<taskId>"
curl -i -X PATCH "http://localhost:8080/api/v1/tasks/$TASK_ID" \
  -H "Authorization: Bearer $TOKEN" \
  -H 'If-Match: "0"' \
  -H "Content-Type: application/json" \
  -d '{
    "status": "DONE",
    "customFields": { "priority_score": 10 }
  }'
```

### 6. Refresh Token Rotation & Logout
```bash
# Rotate refresh token
curl -s -X POST http://localhost:8080/api/v1/auth/refresh \
  -H "Content-Type: application/json" \
  -d '{"refreshToken": "<refreshToken>"}' | jq .

# Switch active tenant
curl -s -X POST http://localhost:8080/api/v1/auth/switch-tenant \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"tenantId": "<otherTenantId>"}' | jq .

# Logout (revokes entire token family in Redis)
curl -i -X POST http://localhost:8080/api/v1/auth/logout \
  -H "Content-Type: application/json" \
  -d '{"refreshToken": "<refreshToken>"}'
```

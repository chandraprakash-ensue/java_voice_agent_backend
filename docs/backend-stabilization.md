# Backend stabilization

## Implementation summary

| Task | Root cause | Implemented change |
| --- | --- | --- |
| Tenant timestamps | Both tenant timestamps used `@CreationTimestamp`. | Hibernate now refreshes `updatedAt` with `@UpdateTimestamp`. The `Instant` fields and existing `TIMESTAMPTZ` columns are preserved. `User` already used the correct annotations. No production bulk entity updates existed. |
| Tenant isolation | `findByIdAndTenant` compared an entity association with a UUID. Derived queries could also match tenantless users when a null tenant ID was supplied. | The user repository compares `u.tenant.id` with the supplied UUID in both scoped retrieval and listing. A missing tenant ID returns no results. The platform-wide Super Admin listing continues to work. |
| Email normalization | Registration computed a normalized email for the existence check but persisted the original request. Request validation ran before trimming. | `EmailNormalizer` applies `trim()` and `toLowerCase(Locale.ROOT)` in registration and login DTO constructors, user creation, and Super Admin bootstrap. Identity queries use PostgreSQL's existing case-insensitive uniqueness expression. Database violations of `users_email_unique` during registration produce the existing HTTP 409 response and roll back creation of the tenant and user. |
| Authorization | The Super Admin tenant listing relied on URL-level checks. | `@EnableMethodSecurity` activates `@PreAuthorize("hasRole('SUPER_ADMIN')")` on the Spring-managed service. The JWT converter still maps the `role` claim to `ROLE_` authorities. Existing URL rules, scopes, and the tenantless Super Admin model are preserved. |
| Integration testing | Database-backed tests used the configured development PostgreSQL instance. | A shared PostgreSQL 17 Testcontainer supplies the datasource and Flyway connection properties. The test classpath configuration does not import local secrets. Flyway applies all migrations and Hibernate validates the schema. Transactional tests roll back, the concurrent registration test cleans up its own committed fixtures, and migration tests use disposable databases inside the same container. |

The current backend has no email verification endpoint, password recovery flow, invitation flow, or member-creation endpoint. The login verification flag and stored verification timestamp are covered by the tests. Future identity flows should use `EmailNormalizer` before validation and lookups.

Tenant-scoped services should derive the tenant identifier from the authenticated user's authorized tenant context and use the scoped repository query. The current API has no tenant-specific user retrieval endpoint. The Super Admin listing remains a platform-wide operation.

## File inventory

Java source paths below are relative to `src/main/java/com/calling/agent_server`, and Java test paths are relative to `src/test/java/com/calling/agent_server`.

| Created file | Purpose |
| --- | --- |
| `user/EmailNormalizer.java` | Shared email normalization policy |
| `src/main/resources/db/migration/V3__normalize_user_emails.sql` | Collision-safe email data upgrade and normalized-value constraint |
| `src/test/resources/application.properties` | Isolated test configuration and test-only JWT signing key |
| `support/PostgresIntegrationTest.java` | Singleton PostgreSQL Testcontainer and dynamic datasource/Flyway connection settings |
| `tenant/repository/TenantPersistenceIntegrationTest.java` | Tenant timestamp regression coverage |
| `user/repository/UserRepositoryIntegrationTest.java` | Tenant isolation regression coverage |
| `user/repository/EmailMigrationIntegrationTest.java` | Legacy migration and conflict rollback verification |
| `auth/service/AuthIntegrationTest.java` | PostgreSQL-backed registration, login and concurrency verification |
| `docs/backend-stabilization.md` | Stabilization results, deployment checks and deferred technical debt |

| Modified file | Purpose |
| --- | --- |
| `pom.xml` | Testcontainers dependency and UTC test JVM |
| `tenant/entity/Tenant.java` | Correct Hibernate update timestamp |
| `user/entity/User.java` | Normalize both tenant-user and Super Admin creation |
| `user/repository/UserRepository.java` | Explicit scoped queries and email lookups consistent with the uniqueness index |
| `auth/dto/RegisterRequest.java`, `auth/dto/LoginRequest.java` | Normalize before Bean Validation |
| `auth/dto/RegisterResponse.java` | Redact diagnostic string representation |
| `auth/service/AuthService.java` | Use normalized input and handle unique-index registration races |
| `bootstrap/SuperAdminBootstrap.java` | Reuse normalized email policy |
| `src/main/resources/application.properties` | Suppress sensitive PostgreSQL constraint error details |
| `config/SecurityConfig.java`, `admin/service/AdminTenantService.java` | Activate and enforce method-level authorization |
| `admin/controller/AdminTenantController.java` | Document the existing filter and service authorization boundary |
| `admin/service/AdminTenantServiceIntegrationTest.java` | Isolated real secured service integration tests |
| `AgentServerApplicationTests.java` | Verify container datasource and migrated application context |

## Database compatibility and migration

The read-only development database audit on 22 December 2026 found PostgreSQL 17.12, six user records, three non-normalized emails, and zero conflicting groups after normalization. All existing emails were ASCII with no control characters. The existing `users_email_unique` index enforces global uniqueness on `LOWER(email)`. PostgreSQL's `lower` follows the existing database collation, which is compatible with the audited email data.

`V3__normalize_user_emails.sql` locks the users table for the collision check and update. If two or more accounts would normalize to the same email, Flyway aborts the transaction with an aggregate conflict count. Account resolution requires explicit approval. The migration keeps the existing global unique index and adds `users_email_normalized_check`, preventing non-normalized storage. It updates only changed emails and their `updated_at` values. User IDs, tenant associations, password hashes, verification timestamps, and `created_at` values remain intact.

The migration was exercised on PostgreSQL 17.11 containers, including an upgrade from V2 with legacy data and an intentionally conflicting upgrade that rolled back. The development database received read-only audit queries. Apply V3 through the normal Flyway startup/deployment process after reviewing a fresh preflight audit of the destination database.

Run the following queries in an authorized database session before deployment. They report counts and index definitions without revealing individual email addresses.

```sql
BEGIN READ ONLY;

SELECT indexname, indexdef
FROM pg_indexes
WHERE schemaname = 'voice_agent_platform' AND tablename = 'users';

SELECT count(*) AS total_users,
       count(*) FILTER (
           WHERE email <> lower(regexp_replace(email, '^[\x01-\x20]+|[\x01-\x20]+$', '', 'g'))
       ) AS non_normalized_users
FROM voice_agent_platform.users;

SELECT count(*) AS conflicting_groups, coalesce(sum(account_count), 0) AS conflicting_users
FROM (
    SELECT count(*) AS account_count
    FROM voice_agent_platform.users
    GROUP BY lower(regexp_replace(email, '^[\x01-\x20]+|[\x01-\x20]+$', '', 'g'))
    HAVING count(*) > 1
) conflicts;

ROLLBACK;
```

If any conflicts appear, resolve them with the account owners and obtain approval before applying V3. Registration logs omit PostgreSQL constraint details and registration DTO string representations are redacted.

## Maven and verification

The sole new dependency is `org.testcontainers:testcontainers-postgresql`, test-scoped and managed at version 2.0.5 by Spring Boot 4.2.1. Maven Surefire runs with UTC as the test JVM timezone to avoid the PostgreSQL timezone alias error observed on Windows. Application timestamps continue using `Instant` and `TIMESTAMPTZ`.

With Docker running, execute the project's normal build.

```powershell
.\mvnw.cmd clean verify
```

The full clean verification completed successfully on 22 December 2026 with 45 tests, 0 failures, 0 errors, and 0 skipped. The existing 30 tests are included. The existing server held the workspace JAR open, so the exact command was run in a temporary source copy with all 45 source/resource files verified by SHA-256 hashes. The copy contained no local secrets file. Maven completed packaging successfully, and the original server continued running.

| Suite | Tests | Coverage |
| --- | ---: | --- |
| `AdminTenantControllerTest` | 16 | Real JWT roles, HTTP 401/403, request validation, listing contract and credential field exclusion |
| `AdminTenantServiceIntegrationTest` | 15 | Existing 12 listing, filtering, member association and query-count tests, plus 3 direct method authorization tests |
| `AgentServerApplicationTests` | 1 | Spring context, container datasource identity, Flyway migration state |
| `AuthIntegrationTest` | 6 | Mixed case and whitespace, validation, duplicate registration, concurrent database constraint, existing verified Super Admin login and identity/admin API access |
| `PasswordConfigTest` | 1 | Password encoding and verification |
| `TenantPersistenceIntegrationTest` | 1 | Creation timestamps, refreshed update timestamp and preserved creation timestamp |
| `EmailMigrationIntegrationTest` | 2 | Legacy data upgrade, database constraints and collision rollback |
| `UserRepositoryIntegrationTest` | 3 | Same-tenant retrieval, cross-tenant exclusion, missing identifiers and tenantless Super Admin isolation |
| **Total** | **45** | **All passed** |

Docker is required for database integration tests. A container startup failure fails the test run. The tests do not use external messaging services; none are implemented in the current backend.

## Manual verification

Use a disposable or staging instance after applying V3. Use test accounts and synthetic credentials.

1. Submit `POST /api/v1/auth/register` with a valid mixed-case email containing surrounding spaces. Expect HTTP 201 and a trimmed, lowercase `email` in the response.
2. Submit `POST /api/v1/auth/login` with a different letter case and the same password. Expect HTTP 200 and the correct user, tenant, and role. Call `GET /api/v1/auth/me` with its bearer token and confirm the subject matches the user.
3. Register the same normalized email with different casing and surrounding whitespace. Expect HTTP 409. Confirm no additional user or tenant was created.
4. Call `GET /api/v1/admin/tenants` with a Super Admin bearer token. Expect HTTP 200 with the existing tenant pagination, admins, members, and member count fields. Call it with a tenant administrator token and a tenant member token and expect HTTP 403. Call it without a token and expect HTTP 401.
5. Run `.\mvnw.cmd '-Dtest=TenantPersistenceIntegrationTest,UserRepositoryIntegrationTest' test` to verify timestamp and tenant-scoped persistence behavior. The current API has no tenant update or scoped user retrieval endpoint to exercise manually.
6. Run `.\mvnw.cmd -Dtest=EmailMigrationIntegrationTest test` to verify both a successful legacy upgrade and rollback when normalization would collide.

## Deferred technical debt

### Tenant member pagination

The MVP `GET /api/v1/admin/tenants` returns every member of each tenant in the requested tenant page. `memberCount` is the total size of that tenant's members collection, including tenant administrators and ordinary members. The payload size, database result size, and mapping memory therefore grow with the number of tenant users even when the tenant page size is bounded.

After the MVP, introduce a dedicated, authorized endpoint such as `GET /api/v1/admin/tenants/{tenantId}/members?page=0&size=20`. Use deterministic ordering, bounded page sizes, and page metadata. Maintain the existing complete `members` collection and `memberCount` contract until clients explicitly migrate to the paginated endpoint.

### Swagger/OpenAPI

Add OpenAPI documentation after the core tenant and Agent APIs are complete. Preserve the default-deny URL rules, service authorization, and tenant ownership checks. Restrict access to documentation as appropriate for the deployment and omit internal or sensitive endpoints and credential fields from publicly accessible specifications.

Both items remain deferred to a later implementation phase.

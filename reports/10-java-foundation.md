# 10 — RLS fix for pooled connections, audit_log insert-only, Java foundation (V11)

Status: **all checks passed, committed and merged into `main`** (commit `83865b9`, merge `542fd14`;
branch `feature/java-foundation` deleted).

## 1. What I did

### Part 1 — `V11__rls_and_audit_fixes.sql` + docs
| Item | How |
|---|---|
| a) policies | A `DO` block loops over `pg_policies` (policy name `tenant_isolation`, current schema), so no table list is hard-coded. For each policy it reads the column from the OLD expression with a regex (`tenant_id`, or `id` for `tenant`) and stops the migration if anything is unexpected (other expression, not `ALL`, not permissive, not `PUBLIC`, WITH CHECK different from USING). Then `ALTER POLICY ... USING (col = NULLIF(current_setting('app.tenant_id', true), '')::bigint)` and the same WITH CHECK **only where one existed** (`tenant` had USING only, so it keeps USING only). `ALTER POLICY` instead of DROP + CREATE: command, roles and permissive flag stay exactly as before. Two checks at the end: no policy still uses `current_setting('app.tenant_id')` without NULLIF; every RLS table still has its policy. Result: `tenant_isolation policies updated: 39`. `owner_login_lookup` has another name, so it is untouched (checked: still `true`, role `erp`). |
| b) audit_log | `REVOKE UPDATE, DELETE ON audit_log FROM erp_app` + function `audit_log_insert_only()` (fixed `search_path`, EXECUTE revoked from PUBLIC) + trigger `BEFORE UPDATE OR DELETE`, like `stock_move`. Table comment updated. |
| c) BLUEPRINT.md | Group 6: `transfer_counterpart_id` (transfers row) and `cash_session_id` (cash sessions row). Two new unticked Pending hardening items (texts from the prompt). |
| d) CLAUDE.md | Section 4: the new rule about functions (REVOKE from PUBLIC, SECURITY DEFINER + search_path + GRANT only to who needs it). |

### Part 2 — Java foundation
| Item | How |
|---|---|
| a) modules | 7 packages under `dz.erp.backend`, each with a `package-info.java` (one-line Javadoc + `@ApplicationModule(displayName = ...)`). `shared` is `Type.OPEN` and listed in `@Modulithic(sharedModules = "shared")` on `BackendApplication`. Test `ModularityTests`: `ApplicationModules.of(BackendApplication.class).verify()` + a check that the 7 modules are detected and `shared` is open. |
| b) tenant context | `shared.tenant`: `TenantId` (record), `TenantContext` (ScopedValue: `runAs`, `callAs`, `current`, `require`), `TenantAwareJpaTransactionManager` (runs `set_config` at transaction begin), `TenantTransactionConfiguration` (makes it the app's transaction manager). |
| c) tests infra | `TestcontainersConfiguration`: image `postgres:18`; no more `@ServiceConnection`; a `DynamicPropertyRegistrar` sets only `spring.datasource.url` and `spring.flyway.url/user/password` (= container owner). The app keeps `username: erp_app` and `password: ${ERP_APP_DB_PASSWORD:erp_app_dev}` from `application.yaml`, so tests use the same password mechanism as dev. |
| d) e2e test | `TenantContextIntegrationTests` (8 tests, pool size 1). See section 3. |
| e) dependencies | **None added.** Everything needed (`spring-modulith-starter-test`, `spring-boot-testcontainers`, `testcontainers-postgresql`, `testcontainers-junit-jupiter`) was already in `pom.xml`. |

## 2. Why ScopedValue (and not ThreadLocal)

ScopedValue fits cleanly with Spring transactions. A Spring transaction lives on the current thread and so does a
ScopedValue binding. The transaction begins inside the `runAs` block, so the transaction manager can read it.

- **No cleanup to forget.** A ThreadLocal must be cleared in a `finally`; if someone forgets, the next request on
  that pooled thread runs as the previous tenant. A ScopedValue exists only inside the block, and it disappears
  even when an exception is thrown (tested).
- **Read-only inside the block**: code can't `set()` another tenant halfway; it can only open a new block.
- Final in Java 25 (no preview flag needed).
- Limits: not inherited by `@Async` / executor threads (those see no tenant, so RLS shows no rows: safe).
  `TenantContext` refuses to switch tenant inside an already-open transaction, because the database setting would
  not follow.

## 3. Test results

- `.\mvnw -q compile` → **exit 0**.
- `.\mvnw test` → **Tests run: 11, Failures: 0, Errors: 0 — BUILD SUCCESS**
  - `BackendApplicationTests.contextLoads` — passes (it was not running before; now on `postgres:18`).
  - `ModularityTests` (2) — pass.
  - `TenantContextIntegrationTests` (8) — pass:

| Test | Proves |
|---|---|
| `appConnectsAsErpAppWithRlsEnforced` | the app's datasource is `erp_app`, `rolsuper = false`, `rolbypassrls = false` |
| `tenantASeesOnlyItsOwnCompany` / `...B...` | via **JdbcClient and via JPA** (`EntityManager` native query): only the own company |
| `withoutTenantNothingIsVisibleAndNoError` | no tenant: empty list, no exception, in a transaction and in auto-commit |
| `noLeakOnTheSamePooledConnection` | A, then no tenant, then B — **same `pg_backend_pid()`**; after A the setting is `''` (the case that crashed before V11) and 0 rows are visible; B then sees only B |
| `writesForAnotherTenantAreRejected` | as A, inserting a company for B → `new row violates row-level security policy` (WITH CHECK still works) |
| `tenantIsGoneAfterTheBlockEvenOnException` | the ScopedValue is gone after the block, also after an exception |
| `cannotSwitchTenantInsideAnOpenTransaction` | no-tenant tx → `runAs(A)` refused; A tx → `runAs(B)` refused; A tx → `runAs(A)` allowed |

  First run: 1 failure, my mistake in the test (I checked the message of Spring's wrapper exception instead of
  the PostgreSQL root cause; the database did refuse the row). Fixed the assertion, rerun: all green.

- **App start on the dev database**: `Migrating schema "public" to version "11 - rls and audit fixes"`,
  `tenant_isolation policies updated: 39`, `Successfully applied 1 migration ... now at version v11`,
  `Executing SQL callback: afterMigrate`, `Started BackendApplication in 4.952 seconds`.
  `pg_stat_activity`: `erp_app | PostgreSQL JDBC Driver | 10`. Then stopped (port 8080 free, 0 erp_app connections).
- psql checks on dev (all inside rolled-back transactions): 39/39 policies use NULLIF; as `erp_app`, after a
  transaction-local `set_config` the next transaction reads `''` and `SELECT count(*) FROM company` returns `0`
  (no error); `erp_app` has INSERT but no UPDATE/DELETE on `audit_log`; UPDATE and DELETE on `audit_log` as the
  owner → `audit_log is insert-only`; `audit_log_insert_only` ACL `{erp=X/erp}` (no PUBLIC).

## 4. In simple words

### How the tenant context works, step by step, for one request (phase B will add steps 1–2)
1. A request arrives; later, Spring Security will know the user, and therefore the tenant (say 7).
2. A web filter will call `TenantContext.runAs(TenantId.of(7), () -> chain.doFilter(...))`. From here, on this
   thread, `TenantContext.current()` returns 7.
3. The controller calls a `@Transactional` service. Spring asks the transaction manager to **begin** a transaction.
4. `TenantAwareJpaTransactionManager` first does the normal work (takes a connection from the Hikari pool,
   `BEGIN`), then sees tenant 7 and runs, on that same connection:
   `SELECT set_config('app.tenant_id', '7', true)`.
5. Every query of the transaction (JPA or JdbcClient: both use the same connection) goes through RLS:
   `tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::bigint` → only tenant 7's rows.
6. The service returns → `COMMIT` (or `ROLLBACK`). PostgreSQL forgets `app.tenant_id`; the connection goes back to
   the pool clean.
7. The `runAs` block ends → the ScopedValue disappears; the thread no longer has a tenant.

If no tenant is set at step 4, nothing is sent: the setting is missing (NULL) or `''`, NULLIF turns `''` into NULL,
`tenant_id = NULL` is never true → **no rows**, no error.

### Why `set_config(..., true)` is transaction-local, and why that prevents leaks
The third argument `true` means "only for the current transaction" (the same as `SET LOCAL`). At COMMIT or
ROLLBACK, PostgreSQL itself throws the value away. So even if the Java code crashes halfway, or forgets something,
the tenant cannot stay on the connection: the database cleans it at the end of every transaction. The next user of
that pooled connection starts with no tenant, so it sees nothing until its own transaction sets its own tenant.
With `false` (session-level), the value would stay on the connection and the next request could read the
previous tenant's data. The only side effect: after the first use, the setting is `''` instead of missing,
which is why V11 adds NULLIF.

### What a Spring Modulith module is
A module is one direct sub-package of `dz.erp.backend` (for example `sales`) and everything under it. Its top-level
package is its **public API**; sub-packages are **internal** by default. Spring Modulith reads the compiled
classes and checks the rules in a normal test (`ModularityTests`): if `sales` uses an internal class of `stock`,
or two modules depend on each other in a cycle, the build fails. It keeps the monolith in clean blocks that
talk through public services or events. `shared` is an **open** module: all its packages are usable by everyone
(it is our shared kernel), and as a *shared module* it is always loaded in module tests.

### Package tree created
```
dz.erp.backend
├── BackendApplication            (@Modulithic(sharedModules = "shared"))
├── platform/package-info.java    tenants, companies, depots, users, roles, numbering, audit
├── masterdata/package-info.java  TVA, units, families, products, prices, customers, suppliers
├── sales/package-info.java       proformas, BL, invoices, credit notes, counter sales
├── purchases/package-info.java   orders, receptions, supplier invoices, landed costs
├── stock/package-info.java       lots, moves, levels, transfers, inventory counts, CMUP
├── payments/package-info.java    payments, allocations, cheques/traites, treasury, cash sessions
└── shared/package-info.java      shared kernel (OPEN)
    └── tenant/
        ├── TenantId.java
        ├── TenantContext.java
        ├── TenantAwareJpaTransactionManager.java
        └── TenantTransactionConfiguration.java
tests: dz.erp.backend.ModularityTests, dz.erp.backend.shared.tenant.TenantContextIntegrationTests
```

## 5. Things noticed but NOT fixed
1. **Database access outside a transaction sees no tenant.** A JdbcClient call without `@Transactional` /
   `TransactionTemplate` runs in auto-commit and returns no rows (safe, but surprising). Rule for later code:
   always access the database inside a transaction. Spring Data repositories already open one.
2. **Only one transaction manager.** If someone later adds a second one (e.g. a `DataSourceTransactionManager`
   for JdbcClient), its transactions would not set the tenant. Keep `TenantAwareJpaTransactionManager` as the only
   one.
3. The failure path (if `set_config` itself fails, the half-begun transaction is rolled back and unbound) is
   written but not covered by a test: it is hard to make `set_config` fail on purpose.
4. `REQUIRES_NEW` inside a tenant block should work (it is a new begin, so `set_config` runs again) but has no
   dedicated test.
5. Each test class with different Spring properties starts its own PostgreSQL container (2 today, ~3 s each).
   With many more test classes, a single shared container would be faster.
6. Modules have no `allowedDependencies` yet; once real code exists, declaring them (e.g. sales → masterdata,
   stock) would make the rules stricter.
7. Test log noise: Mockito "self-attaching" warning (future JDKs) and two HTTP 401 lines from Maven repositories
   (`red-gate MavenFeed`, `flyway-community-db-support`). Harmless today.
8. `TestcontainersConfiguration` became `public` (the integration test lives in another package).
9. BLUEPRINT Group 1 "Isolation" still says `SET LOCAL app.tenant_id`; the app uses
   `set_config(..., true)`, which is the same thing. Wording left as is.

## 6. Files changed (why)
- `backend/src/main/resources/db/migration/V11__rls_and_audit_fixes.sql` — new: NULLIF in every tenant_isolation
  policy (pooled connections no longer crash); audit_log insert-only.
- `BLUEPRINT.md` — Group 6 mentions the two treasury links; 2 new Pending hardening items.
- `CLAUDE.md` — section 4 rule for new functions.
- `backend/src/main/java/dz/erp/backend/BackendApplication.java` — `@Modulithic(sharedModules = "shared")`.
- `backend/src/main/java/dz/erp/backend/*/package-info.java` (7) — declare the modules.
- `backend/src/main/java/dz/erp/backend/shared/tenant/*` (4) — the tenant context and the transaction hook.
- `backend/src/test/java/dz/erp/backend/TestcontainersConfiguration.java` — postgres:18, Flyway as owner, app as
  erp_app.
- `backend/src/test/java/dz/erp/backend/ModularityTests.java` — new: module structure check.
- `backend/src/test/java/dz/erp/backend/shared/tenant/TenantContextIntegrationTests.java` — new: end-to-end
  tenant isolation and no-leak test.

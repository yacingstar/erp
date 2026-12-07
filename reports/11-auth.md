# 11 — Login, sessions, permissions, onboarding CLI (V12)

Status: **all checks passed, committed and merged into `main`** (commit `9f1f7ce`, merge `f517900`;
branch `feature/auth` deleted).

## Dev demo login (dev database only)

| | |
|---|---|
| Tenant | Démo Grossiste (id 10), subscription until 2027-12-31 |
| Company | Démo Grossiste SARL (id 9), depot PRIN (id 7) |
| Login (phone) | **0550000001** (stored as `+213550000001`), or email `demo@example.dz` |
| Password | <printed by onboard-tenant> |

The owner sees everything (35 permissions). There is no "change password" endpoint yet.

## 1. What I did

### CLAUDE.md, section 5
The two rules from report 10: always access the database inside a transaction; `TenantAwareJpaTransactionManager`
is the only transaction manager. Section 3 also documents the onboarding command and the `erp_admin` role.

### Dependencies added (pom.xml)
| Dependency | Why |
|---|---|
| `spring-boot-starter-security` (Spring Security 7.1.2) | login, session security context, CSRF, `@PreAuthorize`, bcrypt (`spring-security-crypto`) |
| `spring-boot-starter-session-jdbc` (Spring Session 4.1.1) | HTTP sessions stored in PostgreSQL (BLUEPRINT decision) |
| `spring-boot-starter-security-test` (test) | the Boot 4 starter that brings `spring-security-test` (the prompt's request) plus its MockMvc auto-configuration |

Nothing else. Spring Session JDBC uses our single `TenantAwareJpaTransactionManager` (checked in its code: it takes
the unique `PlatformTransactionManager` bean), so no second transaction manager was added.

### Migration `V12__auth.sql`
| Item | How |
|---|---|
| lockout columns | `app_user.failed_login_count INT NOT NULL DEFAULT 0` + CHECK `>= 0`, `locked_until TIMESTAMPTZ` |
| `auth_find_user` | the result type changes, so DROP + CREATE (same rules: SECURITY DEFINER, `SET search_path = public, pg_temp`, REVOKE FROM PUBLIC, EXECUTE for `erp_app` only). Also returns `subscription_ends_on`, `failed_login_count`, `locked_until` |
| `auth_record_login_result(user, success)` | same rules. Success: count 0, `locked_until` NULL, `last_login_at = now()`. Failure: count + 1; at 5: `locked_until = now() + 15 min`, count back to 0. One UPDATE, so concurrent failures are counted one after the other. Does not touch `updated_at/by` (bookkeeping, not an edit). Plus policy `owner_login_update` (UPDATE on app_user for the owner role) so it also works with a non-superuser owner, same idea as `owner_login_lookup` in V10 |
| Spring Session tables | copied unchanged from `spring-session-jdbc-4.1.1.jar` (`schema-postgresql.sql`), granted S/I/U/D to `erp_app`, never TRUNCATE. **No tenant_id, no RLS**, explained in a comment: a session is read by its id *before* the tenant is known (the session is what tells us the tenant), the cleanup job deletes expired sessions of all tenants, and it is not business data |
| platform admin path | see section 3 |

### Shared kernel (`shared`)
- `shared.security.CurrentUser` (record: `userId, tenantId, companyId (nullable), depotIds, permissions, isOwner`),
  Serializable (it lives in the session) and a `Principal` whose name is the user id (stored in
  `spring_session.principal_name`, so later we can find/kill all sessions of a user).
- `CurrentUserContext`: ScopedValue like `TenantContext`. **Binding a user also binds its tenant**, so the two can
  never disagree.
- `CurrentUserFilter` + `CurrentUserFilterConfiguration`: servlet filter at order -99, i.e. just after the Spring
  Security filter (-100). For an authenticated request it runs the rest of the chain inside
  `CurrentUserContext.callAs(user)` (= tenant + user scope).
- `shared.audit.AuditedEntity` (mapped superclass, `created_at/by`, `updated_at/by`) + `JpaAuditingConfiguration`
  (`@EnableJpaAuditing`, `AuditorAware` = current user id, time = `Instant.now()`).
- `shared.web.ApiError / ApiException / ApiExceptionHandler`: every error is JSON `{"code","message","details"}`.
- `shared.time.AlgeriaTime`: "today" in Africa/Algiers (subscription end, document year).
- `TenantId` is now Serializable.

### Platform module
Public API (top-level package): `Permission`, `PermissionGroup`, `OnboardingCommand` (entry point used only by
`BackendApplication.main`; Spring Modulith refused the root class using the internal CLI class directly, so I added
this small public door instead of weakening the rule). Everything else is internal (`platform.auth`,
`platform.access`, `platform.onboarding`).

**REST API** (`AuthController`, all JSON):

| Endpoint | Who | Does |
|---|---|---|
| `GET /api/auth/csrf` | anyone | `{"headerName":"X-XSRF-TOKEN","token":"..."}` + sets cookie `XSRF-TOKEN` |
| `POST /api/auth/login` `{"login","password"}` | anyone + CSRF | checks credentials, new session id, new CSRF token, returns *me* |
| `POST /api/auth/select-company` `{"companyId"}` | logged in + CSRF | recomputes permissions for that company, returns *me* |
| `GET /api/auth/me` | logged in | user, tenant, current company, accessible companies, depots, permissions |
| `POST /api/auth/logout` | CSRF | Spring Security's logout: session destroyed, 204 |

Errors: `INVALID_CREDENTIALS` 401 (unknown login and wrong password: same body, and an unknown login still costs one
bcrypt check, so the timing does not tell either), `ACCOUNT_LOCKED` 423 (+ `lockedUntil`), `USER_INACTIVE` /
`TENANT_INACTIVE` / `SUBSCRIPTION_EXPIRED` 403, `COMPANY_NOT_ACCESSIBLE` 403, `UNAUTHENTICATED` 401,
`CSRF_INVALID` 403, `FORBIDDEN` 403, `VALIDATION_ERROR` 400. Never a redirect, never HTML.

Decision I took (please confirm): the *specific* refusals (locked, inactive, suspended, expired) are told **only to
someone who typed the right password**. With a wrong password, everyone gets `INVALID_CREDENTIALS`. So an attacker
learns nothing, and the real user still understands why they cannot get in.

**Sessions**: Spring Session JDBC, cookie `SESSION` (HttpOnly, SameSite=Lax), idle timeout `spring.session.timeout:
2h`. At login: `changeSessionId()` if a session existed (fixation protection), new CSRF token. Anonymous calls
create no session (`NullRequestCache`).

**Re-check on every request**: `SessionValidationFilter` (inside the security chain, before the anonymous filter)
runs one small query in the user's tenant: user active, tenant `ACTIVE`, `subscription_ends_on >= today (Algiers)`.
If not, it destroys the session and clears the context. The request then goes on as anonymous: protected URLs get
401 JSON, the login URL still works.

**Permissions**: at login (automatic if the user has exactly one company) and at select-company:
owner = all codes, all active depots of the company; others = union of `role_permission` of their `user_access` rows
in that company; depots = all active depots if one row has `depot_id NULL`, otherwise the listed ones. Unknown codes
in the database are ignored. They become Spring authorities; `@EnableMethodSecurity` is on, so
`@PreAuthorize("hasAuthority('sales.create')")` works (tested).

### Permission codes (35)
| Group | Codes |
|---|---|
| masterdata | `masterdata.view`, `masterdata.edit`, `masterdata.prices.edit`, `masterdata.cost.view` |
| sales | `sales.view`, `sales.create`, `sales.validate`, `sales.cancel`, `sales.credit_note`, `sales.price_override`, `sales.counter` |
| purchases | `purchases.view`, `purchases.create`, `purchases.validate`, `purchases.cancel`, `purchases.credit_note` |
| stock | `stock.view`, `stock.adjust`, `stock.transfer`, `stock.count` |
| payments / treasury | `payments.view`, `payments.receive`, `payments.pay`, `payments.cancel`, `treasury.view`, `treasury.edit`, `treasury.cash_session` |
| platform | `platform.users.manage`, `platform.settings.edit`, `platform.audit.view` |
| reports | `reports.sales`, `reports.margins`, `reports.stock`, `reports.finance`, `reports.accounting_export` |

Each code has a French description in the enum (for the future role editor). Codes must never change once released.

### Default system roles
| Role | Permissions |
|---|---|
| Propriétaire | all 35 |
| Gérant | all except `platform.users.manage`, `platform.settings.edit` (sees cost prices) |
| Caissier | `masterdata.view`, `sales.view`, `sales.counter`, `stock.view`, `payments.view`, `payments.receive`, `treasury.cash_session` |
| Magasinier | `masterdata.view`, `stock.view`, `stock.transfer`, `stock.count`, `purchases.view`, `purchases.create`, `sales.view` |
| Commercial | `masterdata.view`, `sales.view`, `sales.create`, `stock.view`, `payments.view`, `payments.receive`, `reports.sales` |

Caissier, Commercial and Magasinier never have `masterdata.cost.view` or `reports.margins`. Choices to confirm:
Commercial cannot *validate* documents (the Gérant does) and Magasinier cannot `stock.adjust`.

## 2. Onboarding CLI

Command (dev, in `backend/`, also written in CLAUDE.md section 3):
```
.\mvnw -q package -DskipTests
java -jar target\backend-0.0.1-SNAPSHOT.jar onboard-tenant --name "Démo Grossiste" --company "Démo Grossiste SARL" --owner-name "Propriétaire Démo" --owner-phone 0550000001 --owner-email demo@example.dz --subscription-until 2027-12-31
```
- `BackendApplication.main` sees `onboard-tenant` and runs the tool **instead of** Spring: no web server, no Flyway,
  no Hibernate. Plain JDBC, **one transaction** (commit at the end, rollback on any error).
- Creates: tenant, company, depot PRIN "Dépôt principal", owner user (`is_owner`, random 12-char password printed once,
  stored `{bcrypt}`), the 5 roles + their permissions, a `user_access` row for the owner (Propriétaire, all depots),
  TVA19 19% / TVA9 9% / EXO 0%, units PCS/KG/L/M (FR + AR names), price levels Gros (default) / Demi-gros / Détail,
  customer COMPTOIR "Client comptoir" (Gros), CASH account CAISSE "Caisse principale" in PRIN, the 12
  `document_sequence` rows for the current year (`FA-2026-`, …). No stamp duty brackets.
- Checks the options first (exit 2): required ones, phone normalized to `+213…`, email format, date not in the past.

## 3. The platform admin solution (and why)

**Problem**: `erp_app` cannot create tenants (on purpose), and in production the owner role is not a superuser, so
FORCE RLS applies to it too.

**Chosen**: a NOLOGIN role `erp_admin` + one SECURITY DEFINER function.
1. The CLI connects as the **owner** role (the credentials Flyway already uses on the server), then immediately runs
   `SET LOCAL ROLE erp_admin`. From there, the transaction only has `erp_admin`'s rights: SELECT + INSERT on the 12
   tables it fills, nothing else (no UPDATE/DELETE/TRUNCATE/DDL). It is NOSUPERUSER and **NOBYPASSRLS**.
2. `platform_create_tenant(name, date)` (SECURITY DEFINER, EXECUTE for `erp_admin` only) inserts the tenant and sets
   `app.tenant_id` = new id for the rest of the transaction.
3. Every other row is inserted **under normal RLS**, as that tenant, exactly like the app does.

Why: no BYPASSRLS anywhere (only a superuser can create such a role, and a CREATEROLE owner can create this one); no
new password to store (NOLOGIN); even in dev (superuser owner), `SET ROLE` drops the superuser powers, so dev and tests
go through the same RLS path as production. A small policy `platform_create_tenant` (INSERT on tenant, owner only)
lets the definer function insert the row with a non-superuser owner. BLUEPRINT "Pending hardening" item ticked and
reworded. Still untested with a real non-superuser owner (see section 6).

## 4. Tests

`.\mvnw -q compile` → **exit 0**. `.\mvnw test` → **Tests run: 45, Failures: 0, Errors: 0 — BUILD SUCCESS**.
All integration tests use Testcontainers `postgres:18`, the app connected as `erp_app` (RLS on), MockMvc with the
whole filter chain. Tenants are created with the **real CLI**; a small test "browser" (`ApiClient`) keeps cookies and
does the real CSRF dance (cookie → header).

| Class | Tests | Proves |
|---|---|---|
| `OnboardingIntegrationTests` (7) | creates everything (tenant, company, PRIN, owner phone normalized, `{bcrypt}` hash), 5 roles with exactly their permission sets, master data + 12 sequences + no stamp brackets, **printed password logs in** (company auto-selected, 35 permissions), **all or nothing** (duplicate phone → exit 1, no tenant/company left), wrong options → exit 2, `erp_admin` has no special attribute, `erp_app` can't run `platform_create_tenant`, no function executable by PUBLIC |
| `AuthIntegrationTests` (18) | login by phone in national format with spaces/dashes; by email ignoring case; wrong password and unknown login → identical 401 body, no session; **5 failures → locked 14–16 min, right password → 423, wrong → generic & not counted; after `locked_until` passes → OK, counters cleared**; inactive user 403 (wrong password still generic); suspended tenant: open session → 401 at next request, login → `TENANT_INACTIVE`; expired subscription: same, last day still valid; owner with 2 companies: no auto choice, select → 35 permissions, can switch; cashier: exactly Caissier permissions, no cost price, `@PreAuthorize` probe 403; select-company refused for another company of the tenant, a company of tenant B, an unknown id; tenant A never sees tenant B in `/me` (and vice versa); **deactivating a user → next request 401, session row deleted, cookie expired**; new session id at re-login (old one gone), `max_inactive_interval = 7200`; logout → 204 then 401; unauthenticated → 401 JSON, no `Location`, no session; POST without/with wrong CSRF token → 403 (login, select-company, logout); csrf endpoint token = cookie, new token after login; bad body → 400 JSON |
| `SessionCookieHttpTests` (1) | over **real HTTP** (Tomcat, random port): `SESSION` has `HttpOnly; SameSite=Lax`, `XSRF-TOKEN` has `SameSite=Lax` and no HttpOnly; login + `/me` work; anonymous → 401 JSON |
| `AuditingIntegrationTests` (3) | `created_by/updated_by` = current user, update changes only `updated_by`, no user → NULL, binding a user binds its tenant |
| `PermissionCatalogueTests` (5) | codes unique / well formed / prefixed by their group, role sets, login normalization |
| existing (11) | still green (`ModularityTests` included) |

Problems met on the way (all fixed, honest list):
1. Modulith refused `BackendApplication` → `platform.onboarding.OnboardingCli` (internal type). Fixed with the
   public `platform.OnboardingCommand`.
2. First full run: 1 failure. In a MockMvc test the SESSION cookie had no `HttpOnly`. Cause: in Boot 4 a MockMvc
   context counts as a "WAR deployment", so Spring Session copies the cookie settings from the *mock* servlet
   context, not from `application.yaml`. Not a bug of the app: I moved that check to `SessionCookieHttpTests` (real
   Tomcat), which passes, and curl on the dev app shows the same flags.

**On the dev database**:
- App start: `Migrating schema "public" to version "12 - auth"`, `Successfully applied 1 migration ... now at version
  v12`, `afterMigrate` callback, `Started BackendApplication in 16.4 seconds`. `pg_stat_activity`: `erp_app | 10`.
  App stopped afterwards (port 8080 free; the forked Java process had to be stopped separately).
- CLI run once: exit 0, output above (tenant id 10). Database checked: names with accents correct (`é` = UTF-8
  `c3a9`), Arabic unit names correct, 5 roles, 12 sequences, `{bcrypt}` hash.
- curl, end to end: `/me` without session → `401 {"code":"UNAUTHENTICATED",...}`; `/csrf` → token; login without
  the header → `403`; login with `"0550 00 00 01"` + header → `200` with `Set-Cookie: SESSION=...; Path=/; HttpOnly;
  SameSite=Lax` and a new `XSRF-TOKEN`; `/me` → owner, tenant "Démo Grossiste", current company auto-selected, depot
  PRIN, 35 permissions. Session row: `principal_name = 3`, `max_inactive_interval = 7200`.

## 5. In simple words

**What is a session cookie?** After a good login, the server creates a "session": a row in `spring_session` that
says "this visitor is user 3 of tenant 10, working in company 9, with these permissions". The browser only gets a
random ticket number for that row, in a cookie named `SESSION`. The browser sends the cookie back automatically with
every request, and the server looks the row up. The password is sent once, never again. `HttpOnly` means JavaScript
cannot read the cookie (so a malicious script injected into a page can't steal it); after 2 hours without any
request, the row expires. Because the rows are in PostgreSQL, a restart of the app logs nobody out.

**What is CSRF and how is it blocked?** Cross-Site Request Forgery: you are logged in to the ERP, then you open an evil
site. That site contains a hidden form that POSTs to `https://erp/api/...`. The browser adds your `SESSION` cookie
automatically, so without protection the ERP would think *you* sent it. Defence: at start the SPA gets a second,
random value, the CSRF token, in a cookie `XSRF-TOKEN` that JavaScript *can* read. For every POST/PUT/PATCH/DELETE
the SPA copies that value into a header `X-XSRF-TOKEN`. The server compares header and cookie: they must match. The
evil site can make the browser *send* our cookies, but it can never *read* them (browsers forbid reading another
site's cookies), so it cannot write the right header → 403 `CSRF_INVALID`. `SameSite=Lax` on the cookies is a second
lock: browsers don't even attach them to cross-site POSTs. The token is renewed at login.

**How one request goes from cookie to RLS** (e.g. `GET /api/auth/me`):
1. The browser sends `Cookie: SESSION=abc…`.
2. **Spring Session filter**: decodes the id, loads the row from `spring_session` (no RLS there: we don't know the
   tenant yet), wraps the request so `request.getSession()` returns it.
3. **Spring Security** chain: CSRF check (only for POST/PUT/…); loads the saved security context from the session →
   the principal is our `CurrentUser(userId 3, tenant 10, company 9, permissions…)`.
4. **SessionValidationFilter**: one query in tenant 10: user still active? tenant ACTIVE? subscription OK? If not:
   session deleted, request becomes anonymous.
5. **AuthorizationFilter**: `/api/auth/me` needs a logged-in user → OK (anonymous would get 401 JSON here).
6. **CurrentUserFilter** (right after Spring Security): `CurrentUserContext.callAs(user, …)` → for the rest of this
   request, `CurrentUserContext.current()` = user 3 and `TenantContext.current()` = tenant 10.
7. The controller calls the service; the service opens a transaction. `TenantAwareJpaTransactionManager` runs
   `set_config('app.tenant_id', '10', true)` on that connection.
8. The SQL `SELECT … FROM company …` goes through RLS: only tenant 10's rows exist for it.
9. Commit → PostgreSQL forgets `app.tenant_id`; the scope ends → the thread forgets the user; Spring Session saves
   the "last access" time (restarting the 2-hour clock).

## 6. Things noticed but NOT fixed
1. **Permissions are frozen in the session** until the next login or company switch: if the Gérant removes a role or
   an access, the user keeps the old permissions up to 2 hours (deactivation itself is immediate). Option: recompute
   them in `SessionValidationFilter` (2 small queries per request), or kill the user's sessions by
   `principal_name` when access changes.
2. The per-request re-check does not check that the **current company** is still active / still accessible.
3. **Non-superuser owner not tested**: `GRANT erp_admin TO CURRENT_USER WITH INHERIT FALSE, SET TRUE`, the
   `owner_login_update` / `platform_create_tenant` policies and `SET ROLE erp_admin` are only proven with the dev
   superuser owner. Part of the existing "prod owner with CREATEROLE" pending item.
4. No **change password** / reset endpoint, no user-management API yet; the demo password from the CLI stays until
   then. The owner should be able to change it before a real client gets an account.
5. **Rate limiting**: the lockout is per account. Someone can lock a known account for 15 min on purpose
   (denial of service), and trying many accounts from one IP is not limited. Nginx `limit_req` on `/api/auth/login`
   would help.
6. **Cookie `Secure` flag**: not set explicitly. Spring Session sets it when the request is HTTPS; behind Nginx that
   needs `server.forward-headers-strategy: native` (or `server.servlet.session.cookie.secure: true` in a prod profile).
   Same for the CSRF cookie (`setSecure`).
7. Sessions hold a Java-serialized `CurrentUser`. If the class changes later, old sessions may fail to load (users
   would just log in again; records tolerate added fields). JSON serialization of sessions is an option later.
8. The CLI reads `ERP_DB_URL`, but `application.yaml` still hard-codes the datasource URL; aligning them (same
   variable) would make production config simpler.
9. The Windows console shows accents wrongly in the CLI output (data is correct). Possibly `chcp 65001`, not tested.
10. `document_sequence` rows exist only for the current year: something must create next year's rows (at validation
    or a yearly job). The doc-type codes (`SALES_INVOICE`…) live in the CLI for now; when sales code needs numbers, a
    public enum in platform would be better.
11. `failed_login_count` is not reset when a lock **expires** without a login: harmless (it was set to 0 at lock time).
12. Some files were saved with Windows line endings by my edit script; Git warns "CRLF will be replaced by LF" and
    normalizes them in the commit. No effect on the code.
13. Identity ids on the dev DB start at tenant 10 (gaps from earlier rolled-back psql tests): normal for identity
    columns, not a problem.

## 7. Files changed (why)
- `CLAUDE.md`: section 5 (two transaction rules); section 3 (`erp_admin`, onboarding command).
- `BLUEPRINT.md`: platform admin item ticked, solution described.
- `backend/pom.xml`: the 3 dependencies above.
- `db/migration/V12__auth.sql`: lockout columns, new `auth_find_user`, `auth_record_login_result`, Spring Session
  tables, `erp_admin` + `platform_create_tenant`.
- `application.yaml`: no generated in-memory user; session timeout 2h, schema by Flyway only; HttpOnly/SameSite cookie.
- `BackendApplication.java`: `onboard-tenant` runs the CLI instead of the web app.
- `shared/tenant/TenantId.java` (Serializable), `TenantContext.java` (Javadoc only).
- `shared/security/*` (4): the logged-in user, its scope, the filter that binds it, the filter registration.
- `shared/audit/*` (2): auditing base class and configuration.
- `shared/web/*` (3): JSON errors.
- `shared/time/AlgeriaTime.java`: business "today".
- `platform/Permission.java`, `PermissionGroup.java`: the catalogue. `platform/OnboardingCommand.java`: public CLI door.
- `platform/access/SystemRole.java`: the 5 default roles.
- `platform/auth/*` (7): login normalization, SQL, service, controller, `/me` DTO, security config, per-request check.
- `platform/onboarding/*` (3): the CLI, its options, the inserts.
- Tests: `platform/ApiClient`, `PermissionCatalogueTests`, `auth/AuthIntegrationTests`, `auth/SessionCookieHttpTests`,
  `onboarding/OnboardingIntegrationTests`, `onboarding/OnboardingTestSupport`, `shared/audit/AuditedUnit` (test-only
  entity on `unit`), `shared/audit/AuditingIntegrationTests`.

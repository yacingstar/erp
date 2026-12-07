# CLAUDE.md

Instructions for Claude Code. Read this at the start of every session.

## 1. Project

ERP for Algerian wholesale businesses (grossistes): multi-tenant SaaS, French + Arabic (RTL).
All confirmed decisions live in [BLUEPRINT.md](BLUEPRINT.md). Read it before non-trivial work and
do not contradict it; it changes only by explicit decision of the developer.

## 2. Stack

- Java 25 (LTS)
- Spring Boot 4.2.0
- Spring Modulith 2.2.0 (module boundaries enforced)
- Maven, via the wrapper (`mvnw`) in `backend/`
- PostgreSQL 18 (Docker, see `compose.yaml`)
- Flyway for migrations
- Spring Data JPA (entities/documents) + JdbcClient (reports, raw SQL)
- Frontend (in `frontend/`): React 19.3.1 + Vite 8.3.8 + TypeScript 7.0.2 + Ant Design 6.7.0

## 3. How to run

1. `docker compose up -d` at the repo root (starts PostgreSQL 18 on port 5432, db/user/password: `erp`).
2. `.\mvnw spring-boot:run` in `backend/`.
3. Frontend: `npm run dev` in `frontend/` -> http://localhost:5173
4. Frontend checks, in `frontend/`: `npm test` (all Vitest tests once), `npm run test:watch` (re-runs the tests on
   every save), `npm run lint` (oxlint). Backend tests: `.\mvnw test` in `backend/` (needs Docker: Testcontainers).

`JAVA_HOME` must point to JDK 25.

Database roles and passwords (no real password is in git):
- `erp` = owner role, used ONLY by Flyway (`spring.flyway.user/password`, env `ERP_DB_OWNER_USER` /
  `ERP_DB_OWNER_PASSWORD`, dev default `erp`/`erp` from `compose.yaml`).
- `erp_app` = the role the application connects with. Created by V10. Its password comes from the env
  variable `ERP_APP_DB_PASSWORD`; the Flyway callback `db/migration/afterMigrate.sql` (re)sets it at every
  start, so the database and the app always use the same value.
- Dev: nothing to do. Without the variable, the dev-only default `erp_app_dev` (in `application.yaml`) is used.
  To use another dev password: set `ERP_APP_DB_PASSWORD` before `.\mvnw spring-boot:run`
  (PowerShell: `$env:ERP_APP_DB_PASSWORD = "..."`). The password must not contain a single quote (`'`).
- Production: ops MUST set `ERP_APP_DB_PASSWORD`, `ERP_DB_OWNER_USER`, `ERP_DB_OWNER_PASSWORD` (never the defaults).
- psql as the app role (to test RLS): `docker compose exec postgres psql -U erp -d erp`, then
  `SET ROLE erp_app;` and `SELECT set_config('app.tenant_id', '<id>', false);`.
- `erp_admin` = NOLOGIN role for the onboarding CLI (V12, no superuser, no BYPASSRLS). Nobody logs in as it: the
  CLI connects as the owner role and runs `SET LOCAL ROLE erp_admin`.

Onboarding a new client (tenant) — command-line tool, no web server is started. In `backend/` (PowerShell):
```
.\mvnw -q package -DskipTests
java -jar target\backend-0.0.1-SNAPSHOT.jar onboard-tenant --name "Démo Grossiste" --company "Démo Grossiste SARL" --owner-name "Propriétaire Démo" --owner-phone 0550000001 --owner-email demo@example.dz --subscription-until 2027-12-31
```
- `--owner-email` is optional; `--option=value` also works. One transaction: all or nothing. Exit code 0 = OK,
  1 = failed (nothing created), 2 = wrong options.
- Optional plan limits: `--max-users 5` / `--max-depots 2` (a number > 0, or `unlimited`; left out = unlimited).
  Active users = active users of the tenant; active depots = active depots of ALL its companies. The app refuses to
  create / reactivate a user or create / unarchive a depot over the limit (`PLAN_LIMIT_REACHED`).
- It prints the owner's random password ONCE (only the bcrypt hash is stored).

Changing an existing tenant (same path: owner connection, then `SET LOCAL ROLE erp_admin`, one transaction; prints
old -> new and writes an `audit_log` row `TENANT_UPDATE`; at least one change option):
```
java -jar target\backend-0.0.1-SNAPSHOT.jar update-tenant --tenant-id 10 --subscription-until 2028-12-31
java -jar target\backend-0.0.1-SNAPSHOT.jar update-tenant --tenant-id 10 --status SUSPENDED
java -jar target\backend-0.0.1-SNAPSHOT.jar update-tenant --tenant-id 10 --max-users 5 --max-depots unlimited --plan PRO
java -jar target\backend-0.0.1-SNAPSHOT.jar list-tenants
```
- `--status ACTIVE|SUSPENDED` (suspended: every session ends at its next request, login refused). A limit below the
  current usage is accepted with a WARNING (nobody is deactivated; nothing more can be added).
- `list-tenants` (read-only): id, name, status, plan, subscription end (`EXPIRED` when past), users/max, depots/max.
- Exit codes as above (1 = e.g. unknown tenant id, nothing changed).
- Database: env `ERP_DB_URL` (default `jdbc:postgresql://localhost:5432/erp`) + the owner credentials
  `ERP_DB_OWNER_USER` / `ERP_DB_OWNER_PASSWORD` (dev defaults `erp`/`erp`). The schema must be migrated (start
  the app once first).
- Production (one VPS, Docker Compose, Caddy, backups): everything is in [DEPLOY.md](DEPLOY.md) and `deploy/`. There
  the same CLIs run in the backend image: `docker compose -f compose.prod.yaml run --rm backend onboard-tenant ...`
  (in `deploy/`); with `SPRING_PROFILES_ACTIVE=prod` they refuse the dev defaults above.
- The Windows console may show accents wrongly (code page); the data in the database is correct (checked).
  `chcp 65001` before the command should fix the display (not tested).

Demo data (screenshots, video, README) — a FRESH demo tenant filled through the real REST API by
`tools/seed-demo/seed.mjs` (plain Node, no dependency, nothing to install). On a clean dev database:
1. `docker compose up -d` at the repo root.
2. In `backend/`: `.\mvnw -q package -DskipTests`, then start the app (`.\mvnw spring-boot:run`, or
   `java -jar target\backend-0.0.1-SNAPSHOT.jar`) and wait for "Started BackendApplication".
3. In `backend/`, onboard the demo tenant (prints the owner's password once):
   ```
   java -jar target\backend-0.0.1-SNAPSHOT.jar onboard-tenant --name "Démo Grossiste" --company "Démo Grossiste SARL" --owner-name "Propriétaire Démo" --owner-phone 0550000001 --owner-email demo@example.dz --subscription-until 2027-12-31
   ```
4. At the repo root: `node tools/seed-demo/seed.mjs --base-url http://localhost:8080 --login 0550000001 --password <printed password>`
   (about 1 minute, ~930 API calls). Add `--new-password <pwd>` only if the API asks for a password change first.
- It refuses (exit 1, nothing changed) when the tenant already has products: one run per fresh tenant. Any API error
  stops it at once (exit 1, error code + message printed); a half-filled tenant is not reused: onboard another one.
- Same data at every run (fixed random seed); the document dates cover the 90 days before the day it runs. Counter
  sales and cash sessions are always today (the API dates them itself).
- It prints a summary (counts per kind) and the temporary passwords of the 2 demo users it creates (their logins:
  0770 + the tenant id on 4 digits + 01 / 02).
- Then `npm run dev` in `frontend/` and log in at http://localhost:5173 with the owner's phone and password.

## 4. Database rules (always follow)

- Every schema change = a NEW Flyway file in `backend/src/main/resources/db/migration`
  (`V2__...sql`, `V3__...sql`, ...). NEVER edit a migration that has already been applied.
- Hibernate `ddl-auto` stays `validate`: Flyway creates tables, never Hibernate.
- Primary keys: `BIGINT GENERATED ALWAYS AS IDENTITY`.
- Money and quantities:
  - amounts/totals: `NUMERIC(18,2)`
  - unit prices/costs: `NUMERIC(18,4)`
  - quantities: `NUMERIC(18,3)`
  - Java uses `BigDecimal`, never `double`/`float`, for money and quantities.
- Every business table has `tenant_id` + a Row-Level Security policy, plus
  `created_at`, `created_by`, `updated_at`, `updated_by`.
- Master data is archived (`active` flag), never deleted.
- Validated documents are never deleted or edited: they are cancelled or corrected with a
  credit note (avoir) / return. Only drafts can be deleted.
- Legal numbering is gapless: use the `document_sequence` table, taken inside the validating transaction.
- Every document header table has `currency CHAR(3) NOT NULL DEFAULT 'DZD'`; its lines and amounts are in that currency.
- Integrity across tenants/companies: every reference to company, app_user or role uses a composite FK
  (tenant_id, x_id) -> x (tenant_id, id); every reference to a depot or master-data row uses
  (company_id, x_id) -> x (company_id, id). Foreign keys ignore RLS, so these FKs are what block
  cross-tenant links.
- Ledger tables (stock_move, later payment ledgers) are insert-only: created_at/created_by only, a trigger
  blocks UPDATE/DELETE, corrections are reversal rows.
- stock_level is written ONLY by the stock_move trigger. Java never inserts/updates it; it only reads it.
- Documents without amounts (stock_transfer, inventory_count) have no currency column.
- The app connects as erp_app (no superuser, RLS enforced); Flyway migrates as the owner role.
- Insert a document's stock moves sorted by product_id, then lot_id (avoids deadlocks).
- Every new function: REVOKE EXECUTE ... FROM PUBLIC; SECURITY DEFINER functions always
  SET search_path = public, pg_temp and GRANT EXECUTE only to the role that needs it.

## 5. Architecture

- Modular monolith: one package per module under the main package.
- Modules talk through public services or domain events, never through another module's
  tables or internal classes.
- Spring Modulith verifies the boundaries; do not work around it.
- Always access the database inside a transaction (@Transactional or TransactionTemplate); outside one, no tenant
  is set and RLS shows nothing.
- TenantAwareJpaTransactionManager is the ONLY transaction manager; never add another one.

## 6. Working rules for Claude

- Each step works on its own branch (the prompt names it). Never commit to main.
- Do ONLY what the prompt asks. If something else looks wrong or missing, mention it at the end;
  don't fix it.
- Never add a dependency without saying so and why.
- After code changes, make sure it compiles (`.\mvnw -q compile` in `backend/`) and report the
  result honestly.
- The developer is an intermediate dev who is learning: at the end, explain what you changed and
  WHY, in simple words, file by file, in a short list.
- At the end of every prompt, write your final report (what you did, test results,
  things noticed but not fixed) to reports/NN-short-name.md, NN = the prompt number.
- Commit the work and the report on the branch (reports/ is tracked in git). Do NOT push, do NOT open a pull
  request, never merge, never touch main: the developer pushes the branch and opens the pull request himself.

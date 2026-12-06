# 25 — Production deployment: prod profile, Docker images, Caddy, backups, non-superuser owner, DEPLOY.md (V23)

Status: **all checks green → committed on `feature/deployment`, merged `--no-ff` into `main`, branch deleted.**
(Commit `afea65f` "Add production deployment: prod profile, Docker images, Caddy, backups, non-superuser owner,
DEPLOY.md", merge `f57a695`.)

## Results in one table

| Check | Result |
|---|---|
| `.\mvnw -q compile` | exit 0 |
| `.\mvnw test` | **Tests run: 448, Failures: 0, Errors: 0, Skipped: 3 — BUILD SUCCESS** (9 min 07 s; 429 before + 19 new; the 3 skipped are the opt-in performance tests `ReportsPerformanceTests`, `ImportPerformanceTests` and the new `PartnerImportPerformanceTests`) |
| **`NonSuperuserOwnerProductionTests`** | **4 / 4 green**: PostgreSQL 18.6 started with `deploy/postgres-init/10-erp-roles.sh`, app in profile **prod** on a real Tomcat, Flyway V1..V23 + afterMigrate as `erp_owner` (NOT superuser), the 3 owner policies, the 3 CLIs, login, rate limit, health, `pg_dump` as `erp_backup` + `pg_restore` into a new database. **No migration had to be fixed.** |
| `npm run lint` (oxlint) | **0 warnings, 0 errors** (was 4 warnings) — run inside Linux containers (see "interrupted / redone") |
| `npm test` (vitest) | **29 files, 283 tests passed, no unhandled error**, exit 0 (280 before + 3 new) |
| `npm run build` | OK, largest chunk 403 kB (unchanged) |
| Images | `erp-backend` (603 MB, user `erp:erp`, healthcheck) and `erp-web` (95 MB, Caddy + SPA) build with `docker compose -f compose.prod.yaml build` |
| Local production stack (`compose.local.yaml`, `tls internal`, https://localhost) | all smoke tests below PASS; stopped and deleted afterwards |
| Customer import, 20 000 rows | **create 42.7 s → 2.4 s, update 339.8 s → 9.8 s**; suppliers 34.3 s → 2.5 s (details item 0c) |

**One migration: V23. One dependency added: `spring-boot-starter-actuator`** (version from Spring Boot), why: the health
endpoint with liveness / readiness probes for the Docker healthcheck and `GET /api/health`; every other Actuator endpoint
is switched off. Nothing added to `package.json`.

## What was interrupted and redone (honest list)

1. **The session was cut** while three jobs ran in the background (a full `mvnw test`, the image build, a lint run). On
   resuming I found the leftover Maven + surefire Java processes, a `docker-compose build` and 8 Testcontainers
   containers + Ryuk of that run: I stopped the processes and removed those containers (labels
   `org.testcontainers.sessionId=…`), then ran everything again. The dev stack `erp-postgres-1` / `erp-gotenberg-1`, already
   running before this prompt, was not touched.
2. **Two test runs had failed for reasons outside the code** and were redone: (a) my profiling run, started with
   `Start-Process`, was still running when the next Maven run started — two Maven processes wrote `target/classes` at
   once (`NoClassDefFoundError: PartnerDto`); (b) the VS Code Java extension rebuilds `target/classes` whenever a Java
   file is saved, so editing Java during a test run gave `NoClassDefFoundError: Inputs`. After that I never edited Java
   while Maven ran.
3. **The first image builds failed** and were fixed (all three are in the committed files):
   - web image: `tsc -b` also type-checks the tests and `totals.test.ts` imports `testdata/document-totals.json` (repo
     root) → the web image is now built from the repo root, `frontend/Dockerfile.dockerignore` sends only `frontend/` +
     `testdata/`;
   - backend image: this PC's network was degraded (HTTP to `archive.ubuntu.com` answered 404 by a box on the LAN,
     38 kB/s, one Maven download cut with "Premature EOF") → no more `apt-get install curl` (the healthcheck uses bash's
     `/dev/tcp`, nothing to download), and the dependency download is tried 3 times;
   - Caddy (Alpine) ran in UTC: no zone data in the image → the `Africa/Algiers` zone file is copied from the build stage.
4. The full `mvnw test` once had **1 error** caused by my new dependency: Actuator adds a second
   `RequestMappingHandlerMapping` bean, so `EndpointPermissionTests` (autowired by type) failed → `@Qualifier` in the
   test. Then 448 green.
5. `npm test` showed **unhandled errors that already exist on `main`** (checked with my changes stashed): two test
   fixtures answered `/api/auth/me` with the company object after a save (`me.permissions` undefined). Fixed in the two
   tests (`companySettings.test.tsx`, `masterdata/screens.test.tsx`), not in the app. A run done while Docker and Maven
   were busy also had 2 timeouts in `purchases.test.tsx` / `sales.test.tsx` (files not touched); they passed when run
   again without the extra load.
6. oxlint's Windows binary is **blocked by an Application Control policy** on this PC (`oxlint.win32-x64-msvc.node`), so
   `npm run lint` can't run on Windows here; I ran it in `node:26.13.0-trixie-slim` (and finally inside the web image's
   build stage = exactly the committed sources). Report 24 could still run it on Windows: the policy is new.

## PART 0 — items of report 24

### a) audit_log.company_id (V23)
- Column + composite FK `(tenant_id, company_id) → company`, index `(tenant_id, company_id, at)`.
- **Who writes what**: every `platform.AuditTrail` row (prices, products, customers, imports, company settings,
  documents, payments, cash sessions) = the user's current company; `ACCESS_ADD / UPDATE / REMOVE` = the access's
  company (an access moved from A to B concerns two companies → NULL); users (`USER_*`), roles (`ROLE_*`) and the CLI's
  `TENANT_UPDATE` = NULL (tenant level).
- **The rule of the screen** (`AuditJournal`, read from the database at each request):
  - an **owner** sees every row;
  - anyone else sees the rows of the **companies where one of their roles has `platform.audit.view`**;
  - and the **tenant-level rows only if they have `platform.audit.view` in EVERY active company**. Why: a user or a
    role change can concern any company (a user may work in several, a role is given everywhere); only someone who may
    audit all of them should see it. In a one-company tenant a Gérant therefore sees everything, as before.
  - The filter options (entity types, actions, users) are computed on the visible rows only.
- **Back-fill** of the existing rows in V23 (the insert-only trigger is switched off for that transaction only, NO FORCE /
  FORCE like V13–V22): company-scoped tables by `entity_id`, `company` / `import` = the entity id, `user_access` from the
  `companyId` written in the row.
- Screen: new column « Société » (« Toutes (utilisateurs, rôles, abonnement) » for a tenant-level row), FR + AR.
- Tests: `AuditCompanyScopeIntegrationTests` (2 companies; owner sees 4 rows; Gérant of A sees only A's row, options
  `["COMPANY_SETTINGS"]`, can't reach B's row by id; Gérant of A and B also sees `USER_CREATE` / `ACCESS_ADD`; a third
  company where he has no role → tenant-level rows disappear) + the V23 back-fill on a V22 database (7 kinds of rows,
  trigger enabled again, FORCE RLS back, cross-tenant company refused by the FK). Vitest: the column.

### b) oxlint warnings
The 4 report definitions moved from `ReportScreens.tsx` to `reports/reportDefinitions.ts`; `ReportScreens.tsx` now
exports components only → 0 warnings.

### c) Customer / supplier import on the batch path
`.\mvnw test -Dtest=PartnerImportPerformanceTests -Dperf=true` — 20 000 customers with every column and a « Solde
initial » on every second row (4 136 KB CSV), real HTTP chain, RLS on; then 20 000 suppliers:

| Step | Before (JPA, row by row) | After (batch) |
|---|---|---|
| preview | 0.9 s | 0.2 s (2.4 s in a run under load) |
| **commit, creating** | **42.7 s** | **2.4 s** (6.7 s under load) |
| **commit, `onExisting=update`** | **339.8 s** | **9.8 s** (run under load) |
| suppliers, commit creating | 34.3 s | 2.5 s (6.8 s under load) |

- `PartnerWrites`: `INSERT … SELECT FROM unnest(arrays) RETURNING id, code` / `UPDATE … FROM unnest(arrays)`, 1 000 rows
  per statement, audit columns + version like a JPA save (1 for a new partner, +1 on update).
- The check phase reads the existing partners ONCE (instead of one SELECT per row) and their opening balances ONCE
  (`PartnerOpeningBalances.current(partner, ids)`); the opening balances are written in batch
  (`PartnerOpeningBalances.setAll`, payments module: rows locked, the rule checked again under the lock). The rule of a
  change lives in ONE place (`PartnerOpeningBalances.refusal`), used by the single and the batch paths.
- **A finding worth knowing**: the first batch version still took 237 s on update. `EXPLAIN ANALYZE` in a throw-away
  PostgreSQL 18: after 5 executions PostgreSQL switches the prepared `UPDATE … FROM unnest` to a *generic plan* that
  guesses 10 rows for unnest → a nested loop comparing 20 000 × 1 000 rows, **6 s per chunk** (custom plan: 25 ms).
  Fix: `set_config('plan_cache_mode', 'force_custom_plan', true)` for the import's transaction only.
- Same checks, same messages, same all-or-nothing transaction: the 8 `ImportIntegrationTests`, the opening-balance and
  partner tests pass unchanged.

## PART 1 — production configuration
- **`application-prod.yaml`** (profile `prod`): every URL / credential is `${VAR}` without default (DB URL, owner user +
  password, app password, Gotenberg URL, public base URL, trusted proxy). **`shared.config.ProductionSettingsCheck`**
  (an `EnvironmentPostProcessor`) runs before anything connects and stops the start with ONE list of every missing
  variable, every dev default (`erp`, `erp_app_dev`), a quote in the app password, a non-https public URL; the
  `ProductionSettingsFailureAnalyzer` prints it as « APPLICATION FAILED TO START » + what to do. Never prints a value.
  Cookies: `SESSION` Secure + HttpOnly + SameSite=Lax, `XSRF-TOKEN` Secure + SameSite=Lax (`erp.security.secure-cookies`).
  `server.forward-headers-strategy: native` + `server.tomcat.remoteip.internal-proxies` = Caddy's fixed IP only.
  Logging: console only (Docker rotates), INFO, Hibernate SQL / binds off, no ANSI.
  The CLIs also refuse their dev defaults when `SPRING_PROFILES_ACTIVE` contains `prod`.
- **Login rate limit** (`platform.auth.LoginRateLimiter`, no dependency): 10 **failed** attempts / 5 min per client IP
  and per login (normalized phone / email) → **429 `TOO_MANY_ATTEMPTS`**, `Retry-After`, details `retryAfterSeconds`,
  `retryAfterMinutes`; checked before the password (no bcrypt for a blocked attempt); a success clears its login's
  counter, not its IP's. **Decision to confirm**: the prompt said "10 attempts"; I count only FAILURES, because a
  wholesaler's cashiers all come from the shop's one public IP (20 logins at 8:00 must work). In memory (one backend).
  Login page: « Trop de tentatives de connexion depuis cet appareil ou pour cet identifiant. Réessayez dans N min. » /
  Arabic. Tests: `LoginRateLimiterTests` (4, moving clock), `NonSuperuserOwnerProductionTests` (real values over real
  HTTP, IP from X-Forwarded-For of the trusted proxy), vitest FR + AR.
  The shared test context lifts the per-IP limit (the whole suite logs in from 127.0.0.1 with many wrong passwords).
- **Health**: Actuator with only `health` exposed (`access.default: none`, JMX off, no details / components), probes
  on (readiness = started + database). `/actuator/health/**` is used only by Docker inside the container; Caddy answers
  404 to `/actuator*`. **`GET /api/health`** = `{"status":"UP"}` (200) / 503, `no-store`, anonymous — for the uptime
  monitor.
- **Production roles**: `deploy/postgres-init/10-erp-roles.sh` (the image superuser, first start only) creates
  `erp_owner` (LOGIN, NOSUPERUSER, CREATEROLE, NOCREATEDB, NOBYPASSRLS, owns database `erp`) and `erp_backup` (no
  password = socket only, BYPASSRLS + `pg_read_all_data`, read-only: for `pg_dump`). Flyway runs as `erp_owner`; V10 /
  V12 create `erp_app` / `erp_admin` as before. **Pending items ticked** in BLUEPRINT.
  Why this worked without a migration fix: PostgreSQL 16+ gives a CREATEROLE role ADMIN on the roles it creates (so
  afterMigrate's `ALTER ROLE erp_app PASSWORD` and V12's `GRANT erp_admin TO CURRENT_USER … SET TRUE` are allowed), the
  owner policies were written `TO CURRENT_USER` (V10 / V12), citext is a trusted extension, and the back-fills already
  used NO FORCE / FORCE.

## PART 2 — containers
- `backend/Dockerfile`: Temurin **25.0.5_8** JDK (build with the wrapper = Maven 3.10.0 like dev, tests skipped) → JRE
  noble runtime, Spring Boot layers, user `erp` (uid 10001), `JAVA_OPTS` (70 % of the 2.5 GB container limit,
  `ExitOnOutOfMemoryError`, Algiers), healthcheck on readiness, `ENTRYPOINT` passes arguments → the same image runs
  `onboard-tenant`, `update-tenant`, `list-tenants` (`docker compose … run --rm backend …`, tested).
- `frontend/Dockerfile`: Node **26.13.0** (same as dev) `npm ci` + `npm run build` → **Caddy 2.11.9**-alpine with `/srv`.
- `deploy/Caddyfile`: `{$ERP_DOMAIN}`, `tls {$ERP_TLS}` (the ACME e-mail in production, `internal` locally), zstd / gzip,
  HSTS 1 year, nosniff, Referrer-Policy, X-Frame-Options DENY, Permissions-Policy, no `Server`, body ≤ 11 MB (413 turned
  into the backend's JSON `FILE_TOO_LARGE`), `/actuator*` 404, `/api/*` → backend (Cache-Control no-store if unset,
  CSP `frame-ancestors 'none'` only), the SPA with `try_files` → index.html, `/assets/*` immutable 1 year, the rest
  `no-cache`, JSON access log on stdout (Caddy redacts cookies). **CSP of the SPA**: `script-src 'self'` (the Vite build
  has no inline script), `style-src 'self' 'unsafe-inline'` (Ant Design's CSS-in-JS inserts `<style>` at run time; a
  nonce would need a server rewriting index.html), `img-src 'self' data: blob:` (antd's inline images, previews),
  `font-src 'self' data:`, `connect-src 'self'`, `object-src 'none'`, `base-uri 'self'`, `form-action 'self'`,
  `frame-ancestors 'none'` (DEPLOY.md appendix A).
- `deploy/compose.prod.yaml` (project `erp-prod`): `postgres:18.6-trixie` (not published, tuned for 8 GB, shm 256 MB,
  2 GB), `gotenberg/gotenberg:8.40.0-chromium` (same tag and options as dev, `GotenbergImageTests` checks the three
  places), backend (profile prod, 2.5 GB, grace 30 s), caddy (80 / 443 / 443-udp, volumes `caddy_data` / `caddy_config`,
  fixed IP 172.30.0.10 = the trusted proxy), network `internal` with **no internet**, restart `unless-stopped`, json-file
  logs 10 MB × 5, `TZ=Africa/Algiers` everywhere, every secret from `deploy/.env`; `restic` service in profile `tools`.
  `deploy/.env.example` documents every variable. `ProductionComposeTests` checks exact tags, no `ports:` except Caddy,
  the internal network, the trusted-proxy IP = Caddy's IP, rotation, restart, TZ.

## PART 3 / 4 — backups, updates, CI
- `deploy/backup.sh` (pg_dump `-Fc` as `erp_backup` → `pg_restore --list` check → restic → forget 7 / 4 / 12 + prune →
  `restic check` on Sundays; lock, log `logs/backup.log`, exit code), `systemd/erp-backup.{service,timer}`
  (`OnCalendar=*-*-* 02:30:00 Africa/Algiers`, Persistent), optional `erp-restore-check.{service,timer}` (1st of the
  month 04:00).
- `deploy/restore.sh`: check mode (new database `erp_restore_check`, counts, dropped) / `--force --snapshot <id>` (new
  database checked, backend stopped, `erp` renamed `erp_before_restore_<date>` and KEPT, the new one renamed `erp`,
  backend started, waits for healthy). The restore runs as the image superuser: loading every tenant's rows into tables
  with FORCED RLS needs it (the owner is subject to RLS).
- `deploy/deploy.sh`: `git pull --ff-only`, backup tagged `pre-deploy`, build images tagged with the commit, `up -d`,
  wait healthy, `/api/health`, `ps`, `logs/deploy.log`, `ERP_IMAGE_TAG` kept in `.env`; `--rollback <commit>`.
- `.github/workflows/ci.yml`: backend `./mvnw -B test` (Testcontainers on ubuntu-24.04), frontend `npm ci` / lint /
  test / build, then the two images build + `caddy validate`. Not run (the repo is not on GitHub yet).

## PART 5 — DEPLOY.md
Steps 1–9 as asked (VPS + domain + A record; server hardening; Docker from the official repo, private repo + read-only
deploy key; `.env` with `openssl rand -hex 32`, first start, HTTPS + `/api/health` checks; first tenant with the CLI in
the container; bucket + keys, `restic init`, backup by hand, restore test, timer, monthly restore test; uptime monitor,
logs, disk; deploy / rollback with or without restore; the first-client checklist incl. Law 18-07 / ANPDP) + appendix A
(headers, CSP) + appendix B (the local test, exactly as done here).

## PART 6 — local verification (compose.prod.yaml + compose.local.yaml, https://localhost, tls internal)

| Check | Result |
|---|---|
| start | postgres healthy; init script: « roles erp_owner, erp_backup and database erp created »; Flyway « Successfully applied 23 migrations … v23 » as erp_owner, afterMigrate; backend healthy in ~20 s; « ERP ready (profile prod), public address https://localhost » |
| SPA | `/` 200 HTML; `/app/sales/invoices` 200 (fallback); `/assets/index-*.js` `public, max-age=31536000, immutable` + gzip; index `no-cache`; CSP, HSTS, nosniff, Referrer-Policy, X-Frame-Options, Permissions-Policy present, no `Server` |
| http | `http://localhost/app` → 308 `https://localhost/app` |
| health / actuator | `/api/health` 200 `{"status":"UP"}` no-store; `/actuator`, `/actuator/health`, `/health/readiness`, `/env` → **404** through Caddy |
| CLI in the container | `onboard-tenant` exit 0 (tenant 1), `list-tenants` OK |
| login | 200 through Caddy; `SESSION=…; Secure; HttpOnly; SameSite=Lax`, `XSRF-TOKEN=…; Secure; SameSite=Lax`; the session survives a backend restart |
| rate limit | 10 wrong logins → 401 ×10; 11th → **429 TOO_MANY_ATTEMPTS, Retry-After 298**; with a faked `X-Forwarded-For` → still 429 (Caddy replaces it); the logged-in owner not affected |
| PDF | product + draft proforma via the API → `/pdf?lang=fr` 26 703 bytes, `lang=ar` 48 703 bytes, `application/pdf`, `no-store` (Gotenberg inside the internal network) — saved as `reports/sample-prod-stack-proforma-{fr,ar}.pdf` |
| upload limit | 10.6 MB → 413 `FILE_TOO_LARGE` (backend); 12 MB → 413 same JSON (Caddy `handle_errors`) |
| backup | `restic init`; `./backup.sh` exit 0 in 21 s (snapshot, retention printed); `./backup.sh --tag pre-deploy` OK |
| restore check | `./restore.sh` → `erp_restore_check` restored, schema 23, counts, dropped |
| restore --force | a product SMK2 added after snapshot 5fe27dc1, then `./restore.sh --snapshot 5fe27dc1 --force` → `erp` = SMK1 only, `erp_before_restore_…` = SMK1, SMK2 (kept), backend healthy, `/api/health` 200 |
| deploy.sh | `--rollback local`: up, healthy, `/api/health` OK, status, log |
| isolation | only caddy has host ports; postgres `5432/tcp: null`; backend → internet **blocked**; logs json-file 10m×5 everywhere; all 4 containers in CET (Algiers), PostgreSQL `timezone = Africa/Algiers` |
| stop | `down -v` (11 objects), local files and the throw-away `.env.local` deleted; ports 80 / 443 / 8080 / 5173 free |

## What the developer must do himself (DEPLOY.md)
Rent the VPS and buy the domain (step 1), secure the server (2), install Docker, create the private GitHub repo + deploy
key (3), fill `deploy/.env` with real secrets and keep a copy in a password manager (4), onboard the first tenant (5),
create the bucket and its key, `restic init`, enable the timer, do the first restore test (6), set up the uptime monitor
(7), then follow the checklist of step 9 before the first real client (accountant, Arabic review, legal status, **Law
18-07 / ANPDP: real client data on an EU server needs legal advice or an Algerian host**, backups + restore test, monitor,
demo data removed).

## Things noticed but NOT fixed
1. **The rate limit counts failures only** (see PART 1): please confirm, or say if all attempts should count.
2. The rate-limit counters are in memory: a second backend instance (not planned) would need a shared store.
3. `erp_backup` is created by the init script, i.e. only on a NEW volume; a database created before this step would
   need it created by hand (none exists in production yet).
4. The restore needs the image superuser (documented); its password stays in `.env` (`POSTGRES_SUPERUSER_PASSWORD`).
5. Caddy runs as root inside its container (the official image; it binds 80 / 443). The backend runs as `erp`.
6. `ProductImporter` updates have the same generic-plan risk as the partner import had; its update path (23 s in
   report 24) might also gain from `force_custom_plan` — not asked, not changed.
7. On this PC the oxlint Windows binary is blocked by Application Control: `npm run lint` only works in a Linux
   container / CI until that policy allows it.
8. CI (`.github/workflows/ci.yml`) has not run: the repository is not on GitHub yet.
9. `ERP_PUBLIC_BASE_URL` is required and checked (https) but only logged for now (nothing builds links yet).
10. `restore.sh` keeps every `erp_before_restore_*` database: drop them by hand when sure (the command is printed).
11. Arabic texts added (2 audit labels, the rate-limit message) are mine: covered by the native-speaker review.
12. `reports/` is in `.gitignore`: this report and the sample PDFs are not in git (as before).

## Files, in simple words
**Backend — migration**: `V23__audit_log_company.sql`: audit rows know their company; old rows filled.

**Backend — Java**
- `platform/audit/AuditLog`, `platform/AuditTrail`, `platform/users/UserService`: write the company of each audit row.
- `platform/audit/AuditJournal`: who sees which rows (the rule above), `companyId` / `companyName` in each row.
- `masterdata/importer/PartnerWrites` (new), `CustomerImporter`, `SupplierImporter`, `PartnerColumns`,
  `masterdata/PartnerOpeningBalances`, `payments/opening/OpeningBalances`, `shared/persistence/SqlArrays.date`: the batch
  import.
- `platform/auth/LoginRateLimiter` (new), `AuthController`: the login limit. `SecurityConfiguration`: health public,
  Secure CSRF cookie.
- `shared/web/PublicHealthController` (new): `GET /api/health`.
- `shared/config/ProductionSettingsCheck`, `ProductionSettingsFailureAnalyzer`, `ProductionStartupLog` (new),
  `META-INF/spring.factories`: the prod start check and its clear message.
- `platform/onboarding/OnboardingCli`, `TenantAdminCli`: no dev default in production.
- `application.yaml` (Actuator, limits, secure-cookies default), `application-prod.yaml` (new), `pom.xml` (Actuator).

**Backend — tests**: `NonSuperuserOwnerProductionTests` (+ `…Access`), `AuditCompanyScopeIntegrationTests`,
`LoginRateLimiterTests`, `ProductionSettingsCheckTests`, `ProductionComposeTests`, `CliDbSettingsTests`,
`PartnerImportPerformanceTests` (opt-in); changed: `GotenbergImageTests` (compose.prod.yaml too),
`TestcontainersConfiguration` (per-IP limit lifted), `EndpointPermissionTests` (`@Qualifier`).

**Frontend**: `reports/reportDefinitions.ts` (new) + `ReportScreens.tsx` (lint); `i18n/fr.json`, `ar.json`
(`errors.TOO_MANY_ATTEMPTS`, audit « Société »); `settings/AuditPage.tsx`, `auditApi.ts` (company column); tests:
`pages/LoginPage.test.tsx` (new, 429 FR + AR), `i18n.test.tsx`, `settings/hardening.test.tsx`, and the two fixture
fixes (`settings/companySettings.test.tsx`, `masterdata/screens.test.tsx`).

**Deployment**: `backend/Dockerfile`, `backend/.dockerignore`, `frontend/Dockerfile`, `frontend/Dockerfile.dockerignore`,
`deploy/compose.prod.yaml`, `deploy/compose.local.yaml`, `deploy/Caddyfile`, `deploy/.env.example`,
`deploy/postgres-init/10-erp-roles.sh`, `deploy/backup.sh`, `deploy/restore.sh`, `deploy/deploy.sh`,
`deploy/systemd/*` (4 units), `.github/workflows/ci.yml`, `.gitignore` (deploy secrets / data), `DEPLOY.md` (new).

**Docs**: BLUEPRINT (Deployment / Operations rows, « Audit per company », the two Pending items ticked), CLAUDE.md
section 3 (production pointer).

## In simple words: why each piece matters
- **prod profile + start check**: a forgotten password variable no longer starts the ERP silently with the dev password;
  it refuses to start and says which variable is missing.
- **non-superuser owner**: even the account that migrates the database can't bypass the row-level security; the test
  proves the whole chain works that way before a real server exists.
- **Caddy**: HTTPS certificates renew by themselves; one container serves the screens and forwards `/api`.
- **rate limit**: someone guessing passwords is stopped after 10 tries, without blocking a shop full of cashiers.
- **backups with restic**: encrypted, outside the VPS provider, kept a year, and a restore that never deletes the
  current database.
- **audit per company**: a Gérant of one company no longer reads the journal of the other companies.
- **batch import**: a client's 20 000 customers load in seconds instead of minutes (update: 5.7 min → 10 s).

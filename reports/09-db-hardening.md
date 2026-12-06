# 09 — Database hardening (V9, V10)

Status: **all checks passed, committed and merged into `main`** (commit `a808607`, merge `4eca665`;
branch `feature/db-hardening` deleted).

## 1. What I did

### Step 0 — merge of the previous step
`feature/payments-schema` merged into `main` with `--no-ff` (merge `dba1746`), branch deleted,
`feature/db-hardening` created from `main`.

### Step 1 — `V9__treasury_links.sql`
- `cash_session.notes TEXT`.
- `treasury_movement.cash_session_id`: nullable, composite FK `(company_id, cash_session_id) -> cash_session (company_id, id)`,
  partial index.
- `treasury_movement.transfer_counterpart_id`: nullable, composite FK to `treasury_movement` itself, `UNIQUE`,
  `CHECK (<> id)`. Comment explains the link: because the table is insert-only, the link can only be set on the
  **second** leg inserted (it points to the first; the first one keeps NULL).
- BLUEPRINT.md Group 6: supplier balance formula added.

### Step 2 — `V10__security_hardening.sql` + config
| Item | How |
|---|---|
| a) role `erp_app` | Created in a `DO` block only if missing (`LOGIN NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE NOREPLICATION`). If it already exists with a dangerous attribute, the migration fails on purpose. |
| a) password | See section 2 below (Flyway callback `afterMigrate.sql` + env variable). |
| b) Spring config | `spring.flyway.user/password` = owner (`ERP_DB_OWNER_USER` / `ERP_DB_OWNER_PASSWORD`, dev default `erp`/`erp`). Datasource = `erp_app`, password `${ERP_APP_DB_PASSWORD:erp_app_dev}`, labelled DEV-ONLY. |
| c) grants | `USAGE` on schema; `SELECT, INSERT, UPDATE, DELETE` on all tables, then exceptions: no access to `flyway_schema_history`; `stock_level` SELECT only; `stock_move` / `treasury_movement` SELECT + INSERT only; `tenant` SELECT only (see "decisions"). TRUNCATE is never granted. `ALTER DEFAULT PRIVILEGES` gives future owner-created tables the standard 4 privileges. Identity sequences need **no** grant (verified: inserts work without it). |
| d) definer | `stock_move_apply_level` → `SECURITY DEFINER SET search_path = public, pg_temp`, EXECUTE revoked from PUBLIC. No other existing function needed it (the insert-only functions only raise an error). |
| e) reversal triggers | `stock_move_check_reversal` and `treasury_movement_check_reversal` (BEFORE INSERT): original must exist in the same company, must not be a reversal, same depot/product/lot (or same account), exact opposite quantity/amount. Error `INVALID_REVERSAL` with a DETAIL. |
| f) allocations | `payment_allocation_check_total` (BEFORE INSERT / UPDATE OF payment_id, amount): locks the payment row `FOR UPDATE`, then checks `other allocations + new <= payment.amount`. Plus `payment_check_allocated` (BEFORE UPDATE OF amount on payment, only when lowered) so the rule can't be broken from the other side. Error `ALLOCATION_EXCEEDS_PAYMENT`. `payment_allocation` table comment updated. |
| g) login lookup | `auth_find_user(p_login text)` returns `user_id, tenant_id, password_hash, user_active, tenant_status`, matches `phone` or `email` (email case-insensitive via citext). SECURITY DEFINER, fixed search_path, EXECUTE revoked from PUBLIC and granted to `erp_app` only. |
| h) platform admin | New unticked Pending hardening item added. |

## 2. The password choice (and why)

**Chosen: a Flyway SQL callback `db/migration/afterMigrate.sql` + a Flyway placeholder fed from an env variable.**

- V10 creates `erp_app` with `LOGIN` but no password.
- `afterMigrate.sql` runs after every Flyway migrate (= every app start), as the owner, and does
  `ALTER ROLE erp_app WITH LOGIN PASSWORD '${erp_app_password}'`.
- `application.yaml`: `spring.flyway.placeholders.erp_app_password: ${spring.datasource.password}`, and the
  datasource password is `${ERP_APP_DB_PASSWORD:erp_app_dev}`.

Why:
- **No password in git**: only a placeholder and an obviously fake dev default.
- **One source of truth**: the app's password and the database password come from the *same* property, so they can
  never differ. Dev needs zero manual steps (a fresh clone / fresh Docker volume just works).
- **Production**: ops sets `ERP_APP_DB_PASSWORD`; rotation = change the variable + restart.
- A versioned migration (V10) with the placeholder would run only once, so rotation would need a manual
  `ALTER ROLE`. A "one-time psql command" would be a manual step every developer can forget.
- Callbacks are not stored in `flyway_schema_history` and have no checksum.

Limits: the password must not contain a single quote `'`. Also, my first version used a dollar-quoted string
(`$pw$...$pw$`) to allow quotes, but **Flyway does not replace placeholders inside dollar quotes**: the password
became the literal text `${erp_app_password}` and the app failed to log in. Found it, switched to a normal
quoted literal, restarted: OK.

## 3. Test results

### Backend start
- 1st run: `Migrating schema "public" to version "9 - treasury links"`, `... "10 - security hardening"`,
  `Successfully applied 2 migrations ... now at version v10`, then the app failed to log in as erp_app (the
  dollar-quote bug above).
- 2nd run (after the fix): `Schema "public" is up to date`, `Executing SQL callback: afterMigrate`,
  `HikariPool-1 - Start completed`, `Started BackendApplication in 4.92 seconds`.
- `pg_stat_activity` while running: **`erp_app | PostgreSQL JDBC Driver | 10`** connections (the app), only
  my psql as `erp`. App then stopped.
- `.\mvnw -q compile`: OK (exit 0).

### psql tests (one transaction, `ROLLBACK` at the end; data created as `erp`, tests as `SET ROLE erp_app`)
`current_user = erp_app, rolsuper = f, rolbypassrls = f`. Tenant 1 = id 7, tenant 2 = id 8 (ids from the identity).

| # | Test | Result |
|---|---|---|
| 8 | `current_setting('app.tenant_id', true) IS NULL` → `t`; plain `SELECT count(*) FROM app_user` → **0**; `auth_find_user('+213550000001')` → `1 | 7 | {bcrypt}$2a$10$testhash | t | ACTIVE`; by email `USER.T1@Example.com` → same row; unknown phone → 0 rows | **PASS** |
| 1 | tenant 1 set: tenant-2 companies **0**, customers **0**, users **0**, tenant row **0**; own companies **1** | **PASS** |
| 2 | insert unit / customer with tenant 2 → `new row violates row-level security policy`; `UPDATE customer SET tenant_id = 8` → same error (own-row update still works) | **PASS** |
| 3 | INSERT / UPDATE / DELETE on stock_level → `permission denied for table stock_level` (x3) | **PASS** |
| 4 | TRUNCATE customer / stock_move / treasury_movement → `permission denied` (x3) | **PASS** |
| + | `SELECT` flyway_schema_history → permission denied; `UPDATE tenant` → permission denied; UPDATE/DELETE stock_move and DELETE treasury_movement → permission denied | **PASS** |
| 5 | insert INITIAL_IN +100 as erp_app → stock_level shows `100.000` | **PASS** |
| 6 | stock: other product → `INVALID_REVERSAL ... same depot, product and lot`; same sign +100 → `must be -100.000 ... got 100.000`; partial -50 → rejected; correct -100 → OK, stock_level back to `0.000`; reversing the reversal → `is itself a reversal`; reversing twice → unique violation. Treasury: other account → rejected; same sign → rejected; correct → OK, balance `0.00` | **PASS** |
| 7 | payment 100.00: 60 OK; +50 → `ALLOCATION_EXCEEDS_PAYMENT (already allocated=60.00, new=50.00)`; +40 OK (=100); +0.01 → rejected; raising an allocation to 41 → rejected; lowering the payment to 90 → rejected; raising it to 120 → OK; final allocated 100.00 | **PASS** |

25 errors in the output, all 25 expected; 0 errors in the setup part. After ROLLBACK: 0 tenants left.
ACL of `auth_find_user`: `{erp=X/erp,erp_app=X/erp}` (no PUBLIC).
Extra: login over the network (from another container) as `erp_app` / `erp_app_dev` works; `has_table_privilege`
→ stock_level INSERT `f`, customer TRUNCATE `f`.

## 4. Decisions I took (please confirm)
- **`tenant` is SELECT-only for erp_app** (the prompt said S/I/U/D on business tables; I treated `tenant` as a
  platform table): otherwise a tenant could extend its own `subscription_ends_on` or reactivate itself.
- **Two extra RLS policies `owner_login_lookup`** (SELECT, only for the owner role) on `app_user` and `tenant`.
  The policies are FORCEd, so they also apply to the owner. In dev the owner is a superuser (ignores RLS), but in
  production with a non-superuser owner, `auth_find_user` would otherwise find nobody.
- The allocation rule is checked from both sides (allocation insert/update **and** lowering `payment.amount`).

## 5. Things noticed but NOT fixed
1. **RLS policies break on pooled connections (tested).** After a transaction that used
   `set_config('app.tenant_id', ..., true)`, the setting is `''` (not NULL) for the rest of the connection, and
   every policy fails with `invalid input syntax for type bigint: ""`. It fails closed (error, no leak), but with
   Hikari any query without a tenant on a reused connection will crash. Fix in a new migration:
   `NULLIF(current_setting('app.tenant_id', true), '')::bigint` in all policies.
2. **Tests (`BackendApplicationTests`, Testcontainers) not run.** With `spring.flyway.user` set, Flyway may not use
   the container's connection details and could point to `localhost:5432` with `erp/erp`; and the app connects as
   the container's superuser, so RLS is not tested there. Also the image is `postgres:latest`, not `postgres:18`.
3. Production fallback: if ops forget the env variables, the dev defaults are used silently. A `prod` profile
   without defaults (so startup fails) would be safer.
4. Production owner: must have `CREATEROLE` (to create erp_app and set its password). Not tested here because the dev
   owner `erp` is a superuser; the `owner_login_lookup` policies are therefore also untested in the
   non-superuser case.
5. `ALTER ROLE ... PASSWORD` is plain text in the statement: visible in the PostgreSQL log if `log_statement` is
   `ddl` or `all` (default `none`).
6. `audit_log` gets UPDATE/DELETE for erp_app; an audit log should probably be insert-only like the ledgers.
7. The allocation lock relies on READ COMMITTED (the default). Under REPEATABLE READ the check could miss a
   concurrent allocation.
8. Reversals: `move_type` / source line / `kind` are not required to match the original.
   `transfer_counterpart_id`: no check that the two legs are TRANSFER_OUT/TRANSFER_IN, opposite amounts, different
   accounts.
9. New functions are executable by PUBLIC by default (only matters for future SECURITY DEFINER functions: always
   `REVOKE ... FROM PUBLIC`).
10. BLUEPRINT Group 6 table does not mention `cash_session_id` / `transfer_counterpart_id` yet.

## 6. In simple words

**What is SECURITY DEFINER?** Normally a function runs with the rights of *whoever calls it* (SECURITY INVOKER).
A SECURITY DEFINER function runs with the rights of *the role that owns it* — like a locked door the app can't
open, but a trusted employee (the function) can open it for one precise job. `erp_app` cannot write `stock_level`,
but the trigger function, owned by `erp`, can — and it only ever does "add this move's quantity". Same for
`auth_find_user`: the app can't read all users, but this function returns exactly one user's login data.
Because such a function has more power than its caller, it gets a fixed `search_path = public, pg_temp`, so a
caller can't slip in a fake table with the same name, and its EXECUTE right is given only to who needs it.

**Why must the app not connect as a superuser?** A superuser ignores Row-Level Security and all grants. If the
app were superuser, one bug (a forgotten `WHERE`, a wrong tenant id, an SQL injection) could read or delete the
data of *every* client, `TRUNCATE` a ledger, or drop tables. As `erp_app`, the database itself refuses: other
tenants' rows are invisible, `stock_level` and the ledgers can't be edited, nothing can be truncated. The Java
code is no longer the only guard.

## 7. Files changed (why)
- `backend/src/main/resources/db/migration/V9__treasury_links.sql` — new: notes on cash sessions, link from a
  movement to its cash session and between the two legs of a transfer.
- `backend/src/main/resources/db/migration/V10__security_hardening.sql` — new: app role, grants, definer trigger,
  reversal and allocation triggers, login lookup function.
- `backend/src/main/resources/db/migration/afterMigrate.sql` — new: sets erp_app's password from the env variable at
  every start (no password in git).
- `backend/src/main/resources/application.yaml` — app connects as erp_app; Flyway as the owner; placeholder for the
  password.
- `BLUEPRINT.md` — supplier balance formula; Pending hardening ticked / reworded; platform admin item added.
- `CLAUDE.md` — section 3 (roles and passwords), section 4 (two rules), section 6 (report rule).
- `.gitignore` — `reports/` ignored (so this report is not committed).

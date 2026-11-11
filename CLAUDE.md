# CLAUDE.md

Instructions for Claude Code. Read this at the start of every session.

## 1. Project

ERP for Algerian wholesale businesses (grossistes): multi-tenant SaaS, French + Arabic (RTL).
All confirmed decisions live in [BLUEPRINT.md](BLUEPRINT.md). Read it before non-trivial work and
do not contradict it; it changes only by explicit decision of the developer.

## 2. Stack

- Java 25 (LTS)
- Spring Boot 4.1.2
- Spring Modulith 2.1.1 (module boundaries enforced)
- Maven, via the wrapper (`mvnw`) in `backend/`
- PostgreSQL 18 (Docker, see `compose.yaml`)
- Flyway for migrations
- Spring Data JPA (entities/documents) + JdbcClient (reports, raw SQL)
- Frontend (in `frontend/`): React 19.3.1 + Vite 8.3.8 + TypeScript 7.0.2 + Ant Design 6.7.0

## 3. How to run

1. `docker compose up -d` at the repo root (starts PostgreSQL 18 on port 5432, db/user/password: `erp`).
2. `.\mvnw spring-boot:run` in `backend/`.
3. Frontend: `npm run dev` in `frontend/` -> http://localhost:5173

`JAVA_HOME` must point to JDK 25.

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

## 5. Architecture

- Modular monolith: one package per module under the main package.
- Modules talk through public services or domain events, never through another module's
  tables or internal classes.
- Spring Modulith verifies the boundaries; do not work around it.

## 6. Working rules for Claude

- Each step works on its own branch (the prompt names it). Never commit to main and never merge
  unless the prompt says so.
- Do ONLY what the prompt asks. If something else looks wrong or missing, mention it at the end;
  don't fix it.
- Never add a dependency without saying so and why.
- After code changes, make sure it compiles (`.\mvnw -q compile` in `backend/`) and report the
  result honestly.
- The developer is an intermediate dev who is learning: at the end, explain what you changed and
  WHY, in simple words, file by file, in a short list.
- Don't commit unless the prompt says to.

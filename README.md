# ERP Grossiste

A multi-tenant ERP for Algerian wholesale distributors, in English, French and Arabic (right to left).

Algerian wholesalers (grossistes) buy from manufacturers and importers and sell to shops, restaurants and smaller
resellers, often from several depots. They issue proformas, delivery notes and invoices with Algerian legal mentions
(RC, NIF, NIS, AI), apply TVA at 19 %, 9 % or exempt, charge stamp duty on cash invoices, and collect cash, cheques
and traites. This application covers that daily work: products and prices, purchases, stock per depot, sales,
payments and debts, counter sales, printed documents and the exports their accountant asks for.

Status: Portfolio project — complete v1, not in production.

## Screenshots

| Dashboard |
|---|
| ![Dashboard](docs/screenshots/dashboard-en.png) |

| Validated sales invoice | Products |
|---|---|
| ![Sales invoice FA-2026-00001](docs/screenshots/invoice-en.png) | ![Product list](docs/screenshots/products-en.png) |

| Customer statement | Counter sale |
|---|---|
| ![Customer statement](docs/screenshots/statement-en.png) | ![Counter sale screen](docs/screenshots/counter-en.png) |

| Dashboard in French | Dashboard in Arabic |
|---|---|
| ![Dashboard in French](docs/screenshots/dashboard-fr.png) | ![Dashboard in Arabic, right to left](docs/screenshots/dashboard-ar.png) |

Printed invoice: [French](reports/30-screens/invoice-FA-2026-00001-fr.pdf) /
[Arabic](reports/30-screens/invoice-FA-2026-00001-ar.pdf).

All data in the screenshots is fictitious, created by the demo data script.

## What it does

The interface is in English, French or Arabic (right to left), chosen by each user. Printed documents and the
accountant exports stay in French, Arabic or bilingual, as used in Algeria.

**Master data**
- Products with base unit, packagings, barcodes, TVA rate, three price levels (gros, demi-gros, détail) and cost.
- Product families, customers (fiscal IDs, credit limit, price level, tax regime) and suppliers.
- Excel import of products, customers and suppliers, with a downloadable template.

**Purchases**
- Order, reception (partial or complete), supplier invoice, credit note and returns.
- One supplier invoice can group several receptions; a direct invoice is also possible.
- Landed costs (transport, customs) spread over the lines by value or by quantity.

**Stock**
- Stock per depot and per lot, with expiry dates and FEFO suggestions.
- Transfers between depots, inventory counts, opening stock.
- Weighted average cost (CMUP), stock card per product, stock valuation.

**Sales**
- Proforma, delivery note, invoice (one invoice can group several delivery notes), credit note with or without goods
  returned.
- Price control by price level and maximum discount, below-cost and credit-limit checks with explicit confirmation.
- Counter sale screen: scan or type a code, keyboard shortcuts, payment and change, 80 mm ticket.

**Payments and cash**
- Customer and supplier payments in cash, cheque, traite, transfer or card; one payment can pay several invoices.
- Cheque and traite follow-up (in hand, deposited, cleared, bounced).
- Cash boxes with opening and closing sessions, bank and CCP accounts, transfers between accounts, refunds.
- Customer and supplier statements, debt aging, opening balances.

**Printing**
- PDF documents in French, Arabic (right to left) or bilingual: A4 documents and the 80 mm counter ticket.
- Drafts are printed with a watermark, cancelled documents with « ANNULÉ / ملغى ».

**Reports and accountant exports**
- Dashboard with the month's sales chart and top products and customers.
- Reports on sales, margins, purchases, stock movements and the cash journal, each exportable to Excel.
- Accountant exports (Excel): sales journal, purchase journal, payments journal, TVA summary, annual customer
  summary.

**Users and roles**
- Users log in with a phone number or an email; roles are sets of permissions (for example `sales.counter`,
  `payments.cancel`, `masterdata.cost.view`).
- Each user can be limited to some depots; an audit log records sensitive actions.

**Multi-company and multi-depot**
- One tenant (the client) can hold several companies; each company has its own depots, numbering and settings.
- Plan limits per tenant (active users, active depots), set by the onboarding command-line tool.

## Architecture

```mermaid
flowchart LR
    B[Browser<br/>React SPA, FR / AR] -->|HTTPS| C[Caddy<br/>static files + reverse proxy]
    C -->|/api| S

    subgraph S[Spring Boot - modular monolith]
        direction TB
        PL[platform]
        MD[masterdata]
        PU[purchases]
        ST[stock]
        SA[sales]
        PA[payments]
        RE[reports]
        PR[printing]
        SH[shared]
    end

    S -->|JDBC, role erp_app| DB[(PostgreSQL 18<br/>Row-Level Security)]
    S -->|HTML to PDF| G[Gotenberg<br/>headless Chromium]
```

Each box inside Spring Boot is a Spring Modulith module (a Java package). Modules call each other only through
public services; `shared` is the small shared kernel (tenant context, totals, error handling). `reports` owns no
table: it reads through the other modules' public read API.

Stack (versions from `backend/pom.xml`, `frontend/package.json` and the compose files):

| Layer | Technology |
|---|---|
| Backend | Java 25, Spring Boot 4.2.0, Spring Modulith 2.2.0, Spring Security with Spring Session JDBC, Spring Data JPA + JdbcClient, Flyway, Apache POI 6.0.0 (Excel) |
| Database | PostgreSQL 18 |
| PDF | Thymeleaf templates converted by Gotenberg 8.40.0 (Chromium) |
| Frontend | React 19.3, TypeScript 7.0, Vite 8.4, Ant Design 6.7, TanStack Query 5, React Router 8, i18next, Chart.js 4.6 |
| Tests | JUnit 5 + Testcontainers (real PostgreSQL and Gotenberg), Vitest |
| Deployment | Docker Compose on one VPS, Caddy 2.11 (HTTPS), nightly encrypted backups with restic |

## Technical decisions worth reading

1. **Tenant isolation in the database, not only in Java.** Every business table has `tenant_id` and a Row-Level
   Security policy; the application connects as a role without superuser or `BYPASSRLS` rights, so a missing filter
   in Java returns nothing instead of another client's data. Foreign keys ignore RLS, so references use composite
   keys such as `(tenant_id, company_id)` that make a cross-tenant link impossible.
   See [V1__platform.sql](backend/src/main/resources/db/migration/V1__platform.sql) and
   [V10__security_hardening.sql](backend/src/main/resources/db/migration/V10__security_hardening.sql).

2. **Stock as an insert-only ledger.** Every quantity in or out is a row in `stock_move`; a trigger blocks
   `UPDATE` and `DELETE` and keeps `stock_level` equal to the sum of the moves. Java never writes `stock_level`.
   A mistake is corrected by a reversal row, so the history is always complete.
   See [V7__stock.sql](backend/src/main/resources/db/migration/V7__stock.sql).

3. **Gapless legal numbering.** Algerian invoices need consecutive numbers. The number is taken from a
   `document_sequence` row, locked inside the transaction that validates the document; if validation fails, the
   number is rolled back with it. Drafts have no number.
   See [DocumentNumbering.java](backend/src/main/java/dz/erp/backend/platform/DocumentNumbering.java).

4. **Money with fixed scales.** Amounts are `NUMERIC(18,2)`, unit prices `NUMERIC(18,4)`, quantities
   `NUMERIC(18,3)`, and Java uses `BigDecimal` with explicit rounding, never `double`. The totals rules (line
   discount, global discount spread to the cent, TVA per rate, stamp duty) live in one class, and the same test
   cases in [testdata/document-totals.json](testdata/document-totals.json) run against the Java and the TypeScript
   implementations. See [DocumentTotals.java](backend/src/main/java/dz/erp/backend/shared/totals/DocumentTotals.java).

5. **Module boundaries checked by a test.** The backend is one deployable, split into modules that may not use
   each other's internal classes or tables. Spring Modulith verifies this in a normal unit test, so a wrong
   dependency fails the build. See [ModularityTests.java](backend/src/test/java/dz/erp/backend/ModularityTests.java).

6. **Validated documents are never edited.** Once validated, an invoice keeps a copy of the customer and company
   data it was issued with, and it cannot be cancelled: it is corrected by a credit note. Only proformas and
   delivery notes can be cancelled, with a reason, and their stock moves are reversed.
   See [SalesValidationService.java](backend/src/main/java/dz/erp/backend/sales/document/SalesValidationService.java).

7. **Server sessions and CSRF instead of JWT.** The browser holds an httpOnly session cookie; sessions live in
   PostgreSQL, and every request checks the user and the tenant again, so a deactivated user or a suspended tenant is
   logged out at the next request. Every write
   request carries a CSRF token. See
   [SecurityConfiguration.java](backend/src/main/java/dz/erp/backend/platform/auth/SecurityConfiguration.java).

8. **Request ids and error references.** Each request gets an id that appears in the logs and in error responses;
   the user sees a short reference they can give to support, which leads straight to the log lines.
   See [RequestIdFilter.java](backend/src/main/java/dz/erp/backend/shared/web/RequestIdFilter.java) and
   [ApiExceptionHandler.java](backend/src/main/java/dz/erp/backend/shared/web/ApiExceptionHandler.java).

## Quality

- Backend: 459 tests (JUnit 5) in 65 test classes, plus 3 performance tests that run only on request
  (`-Dperf`). Integration tests run against a real PostgreSQL 18 and a real Gotenberg started by Testcontainers,
  with the same migrations, roles and RLS policies as production.
- Frontend: 287 tests (Vitest) in 29 files.
- CI (GitHub Actions, [ci.yml](.github/workflows/ci.yml)), three jobs: backend tests; frontend lint, tests and
  build; production images build and Caddyfile check.
- Dependabot opens weekly update pull requests for Maven, npm, the Docker images and the GitHub Actions
  ([dependabot.yml](.github/dependabot.yml)).
- Size: about 35,700 lines of Java (13,600 more in tests), 19,000 lines of TypeScript (5,300 more in tests),
  23 Flyway migrations.

## Run it locally

Prerequisites: JDK 25 (`JAVA_HOME` pointing to it), Docker, Node.js 26. Commands below are for PowerShell
on Windows; on Linux or macOS use `./mvnw` and forward slashes.

1. Start PostgreSQL and Gotenberg, at the repository root:
   ```
   docker compose up -d
   ```
2. Build and start the backend, in `backend/` (wait for "Started BackendApplication"):
   ```
   .\mvnw -q package -DskipTests
   .\mvnw spring-boot:run
   ```
3. Create a demo client (tenant), in `backend/`. The command prints the owner's password once:
   ```
   java -jar target\backend-0.0.1-SNAPSHOT.jar onboard-tenant --name "Démo Grossiste" --company "Démo Grossiste SARL" --owner-name "Propriétaire Démo" --owner-phone 0550000001 --owner-email demo@example.dz --subscription-until 2027-12-31
   ```
4. Fill it with demo data through the REST API, at the repository root (about one minute):
   ```
   node tools/seed-demo/seed.mjs --base-url http://localhost:8080 --login 0550000001 --password <printed password>
   ```
5. Start the frontend, in `frontend/`:
   ```
   npm install
   npm run dev
   ```
6. Open http://localhost:5173 and log in with the phone number `0550000001` and the password printed in step 3.

Tests: `.\mvnw test` in `backend/` (needs Docker) and `npm test` in `frontend/`.
Production deployment (one VPS, Docker Compose, Caddy, backups) is described in [DEPLOY.md](DEPLOY.md).

## Repository map

| Path | Content |
|---|---|
| [backend/](backend/) | Spring Boot application: one package per module, Flyway migrations, tests |
| [frontend/](frontend/) | React single-page app, English, French and Arabic |
| [deploy/](deploy/) | Production Compose file, Caddyfile, backup and restore scripts, systemd timers |
| [tools/seed-demo/](tools/seed-demo/) | Script that fills a fresh tenant with demo data through the REST API |
| [tools/screenshots/](tools/screenshots/) | Script that takes the screenshots of this README from a running dev stack |
| [testdata/](testdata/) | Totals test cases shared by the backend and frontend tests |
| [reports/](reports/) | One report per numbered prompt: what was done, test results, open points |
| [BLUEPRINT.md](BLUEPRINT.md) | All confirmed product and technical decisions |
| [DEPLOY.md](DEPLOY.md) | Production setup, step by step |
| [CLAUDE.md](CLAUDE.md) | Working rules for Claude Code and the local run commands |

## How it was built

Product design, architecture, business rules, review and testing are by the author, Laib Ahmed Yacine. 
Most of the code was written with Claude Code, following numbered prompts that the author planned and reviewed,
the later ones designed with Claude as an architecture assistant. Each prompt ran on its own branch and was
merged through a pull request after review and CI. The [reports/](reports/) folder holds the report of each prompt.

## License

All rights reserved — the code is public for reading; see [LICENSE](LICENSE).

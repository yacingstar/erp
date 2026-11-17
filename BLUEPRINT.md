# ERP Blueprint — Algeria Wholesale

Confirmed project reference. Change it only by explicit decision.

## 1. Business

| Topic | Decision |
|---|---|
| Market | Algeria, whole country |
| Builder | Solo, part-time, intermediate dev (Java + JS/TS) |
| Target customer | Wholesale / distribution (grossistes): food, cosmetics, building materials, auto parts, hardware |
| Build path | From scratch, own product |
| Pricing | Yearly subscription paid upfront (plans by users / depots) + one-time setup & training fee |

## 2. Product

### Releases

| Release | Scope |
|---|---|
| **v1.0** | Core (below) + counter sale (vente comptoir) — first sellable version |
| **v1.1** | Delivery tracking: tournées, drivers, cash collected per driver |
| **v1.2** | Sales rep mobile (online) |
| **v2.0** | Full SCF accounting: general ledger, journals, balance sheet, P&L, G50 preparation |

### v1.0 core

| Module | Contents |
|---|---|
| Setup | Company info (RC, NIF, NIS, AI, RIB), users & roles, depots, document numbering, TVA rates, droit de timbre |
| Master data | Products (units, barcode, 3 price levels gros / demi-gros / détail, cost), families, customers (fiscal IDs, credit limit, price level), suppliers |
| Sales | Proforma → Bon de livraison → Facture (grouping several BLs), returns, avoirs, PDF in FR / AR / bilingual |
| Purchases | Bon de commande → Bon de réception → supplier invoice, returns |
| Stock | Stock per depot, transfers, inventory counts, CMUP (weighted average cost), movement history |
| Payments & créances | Cash, cheques (incl. bounced), traites with due dates, transfers, partial payments, customer/supplier statements, debt aging |
| Reports | Daily sales, margins, stock value, top products/customers, TVA summary |
| Accountant export | Excel/CSV of invoices and payments |
| Counter sale | Fast sale screen at the depot counter + receipt printing |

### Constraints

| Topic | Decision |
|---|---|
| Deployment | Cloud only |
| Connectivity | Always online, no offline mode (advise clients to keep a 4G backup) |
| Languages | French + Arabic (RTL) from day 1; documents FR / AR / bilingual |
| Currency | DZD only in v1; every document stores its currency (`currency`, default DZD); master-data prices and costs are in the company currency (`company.currency`) |
| Localization | RC/NIF/NIS/AI on documents, TVA 19% / 9% / exempt, droit de timbre on cash payments, IFU-regime clients, gapless legal numbering |
| Design rule | Data model is ledger-ready from day 1 so v2.0 accounting plugs in |

## 3. Tech

| Layer | Decision |
|---|---|
| Architecture | Modular monolith, module boundaries enforced by Spring Modulith; modules talk via services/domain events, never each other's tables |
| Tenancy | One PostgreSQL DB, `tenant_id` on every table, Row-Level Security; multi-company per tenant (Tenant → Company → Depot) |
| Language | Java 25 LTS |
| Framework | Spring Boot + Spring Modulith |
| Build | Maven |
| Database | PostgreSQL |
| Data access | Spring Data JPA (documents/entities) + JdbcClient (reports, raw SQL) |
| Migrations | Flyway |
| Auth | Spring Security, session cookies (httpOnly), sessions in PostgreSQL (Spring Session JDBC) |
| API docs | springdoc OpenAPI (+ generated typed client for React) |
| Frontend | React + Vite SPA (ERP only, no marketing site) |
| UI library | Ant Design (RTL + fr_FR / ar locales) |
| Frontend data | TanStack Query |
| i18n | react-i18next |
| PDF | Thymeleaf HTML templates → Gotenberg (headless Chromium), module `printing`. Image `gotenberg/gotenberg:8.40.0-chromium` (exact tag, same in compose.yaml and the tests), reachable only by the backend. A4 documents + 80 mm counter ticket, FR / AR (right to left) / bilingual, Latin digits, drafts with a « BROUILLON » watermark, cancelled documents with their number and an « ANNULÉ / ملغى » watermark, Noto Sans + Noto Naskh Arabic embedded (OFL). Legal texts in `printing.LegalMentions` only |
| Tests | JUnit + Testcontainers |
| Deployment | Docker Compose on one VPS (`deploy/compose.prod.yaml`): Caddy (automatic Let's Encrypt HTTPS, the SPA as static files, `/api/*` → backend), Spring Boot (profile `prod`), PostgreSQL 18, Gotenberg; only Caddy is published (80 / 443). GitHub Actions CI (backend tests, frontend lint / test / build, image build). Step by step: `DEPLOY.md` (prompt 25) |
| Hosting | EU VPS (Hetzner/OVH) for dev/test/demo; Algerian host for production before first paying client. Start size 4 vCPU / 8 GB |
| Operations | Nightly backup 02:30 Algiers: `pg_dump -Fc` (role `erp_backup`) → restic (encrypted) → S3-compatible bucket at another provider, retention 7 daily / 4 weekly / 12 monthly, monthly restore test (`deploy/backup.sh`, `restore.sh`, systemd timers); external uptime monitor on `GET /api/health`; Docker log rotation |

## 4. Database foundations

| Topic | Decision |
|---|---|
| Primary keys | `BIGINT GENERATED ALWAYS AS IDENTITY` |
| Amounts / totals | `NUMERIC(18,2)` |
| Unit prices / costs (CMUP) | `NUMERIC(18,4)` |
| Quantities | `NUMERIC(18,3)` |
| Deleting | Master data archived (`active` flag); validated documents never deleted — cancelled or corrected by avoir/return; only drafts can be deleted |
| Audit | `created_at`, `created_by`, `updated_at`, `updated_by` on every table + one `audit_log` table (user, time, record, old → new values as JSONB) for important changes |

### Group 1 — Platform (`backend/src/main/resources/db/migration/V1__platform.sql`)

| Topic | Decision |
|---|---|
| Hierarchy | Tenant (pays) → Company (legal entity, RC/NIF/NIS/AI, tax regime NORMAL/IFU) → Depot (store or warehouse, holds stock) |
| Company print settings | `company.logo` (BYTEA, PNG / JPEG ≤ 500 KB, own endpoints) and `company.document_language` (FR / AR / BILINGUAL, default FR) (V14); `company.capital_social` (NUMERIC(18,2), printed « Capital social : … DA » in the header when set) (V15) |
| Tables | `tenant`, `company`, `depot`, `app_user`, `role`, `role_permission`, `user_access`, `document_sequence`, `audit_log` |
| Login | Phone OR email (unique system-wide) + password |
| Roles | Ready-made roles per new tenant + owner can create custom roles; permission codes fixed in Java |
| Access | `user_access` = user + company + depot (NULL = all depots) + role; `is_owner` sees everything |
| System roles | `role.system_code` (V13) = stable code of the ready-made roles: `OWNER`, `MANAGER`, `CASHIER`, `STOREKEEPER`, `SALES` (NULL for custom roles, unique per tenant). A migration that grants a new permission to system roles selects them by this code, never by the role name |
| Numbering | Gapless, per company + doc type + year; optional per-depot series with prefix (confirm with accountant) |
| Isolation | RLS on every table via `SET LOCAL app.tenant_id`; app connects with a non-superuser role; login lookup via SECURITY DEFINER function |

**Users & roles rules** (prompt 22, V18; implemented in `platform.users`, `platform.plan`, `platform.auth`):

| Topic | Rule |
|---|---|
| Who manages | `platform.users.manage` in the current company. An owner manages every company; anyone else only the companies where one of their roles has `platform.users.manage` (`COMPANY_NOT_MANAGEABLE`). They see the users with an access in those companies (or without any access) and only those accesses; another tenant's or company's user is "not found" |
| New user / reset | A random temporary password (12 characters) returned ONCE by the API (only its bcrypt hash is stored); `app_user.must_change_password = true`. Reset also clears the lock and ends the user's sessions |
| Forced change | While `must_change_password`, login works but the session may only call `me`, `change-password`, `logout` (+ csrf, `me/language`); everything else → 403 `PASSWORD_CHANGE_REQUIRED` (read from the database at each request). The SPA shows only « Choisissez votre mot de passe » |
| Safety | Only an owner creates / edits / deactivates an owner or gives / takes `is_owner` (`OWNER_ONLY`); the last active owner can't be deactivated nor lose `is_owner` (`LAST_OWNER`); nobody deactivates themself, resets their own password here or removes their own last access; identity / password / active of a user with accesses in a company the manager doesn't manage → `USER_NOT_MANAGEABLE` |
| No privilege escalation | A non-owner can't give a role whose permissions they don't all have in that company, nor add to a role a permission they don't have in the current company (`PERMISSION_ESCALATION`), nor change a role given in a company they don't manage (`ROLE_USED_ELSEWHERE`) |
| Roles | System roles are read-only (copied by « Dupliquer »). Custom roles: name unique per tenant, known permission codes only, archived (`role.active`) only when nobody has them (`ROLE_IN_USE`); an archived role can't be given |
| Sessions | Permissions and depots live in the session, so after a change of a user's accesses, owner flag, deactivation or password reset, ALL their sessions are ended (by `principal_name`, after the commit); a role's permission change ends the sessions of every user who has it |
| Audit | Every change writes an `audit_log` row (`USER_*`, `ACCESS_*`, `ROLE_*`, CLI `TENANT_UPDATE`: who, what, old → new), never a password, hash or session id |
| Plan limits | `tenant.max_users` / `max_depots` (NULL = unlimited), set by the CLI (`onboard-tenant` / `update-tenant`). Creating / reactivating a user over the limit, creating / unarchiving a depot over it → 409 `PLAN_LIMIT_REACHED` (`resource`, `current`, `max`). Active users = active `app_user` rows of the tenant; active depots = active depots of all its companies |
| Settings view | `platform.settings.view` (V22): reads company info, depots, stamp duty brackets (screens read-only); `.edit` still needed to change them. Granted to the OWNER / MANAGER system roles (by `system_code`) |
| Audit per company | (prompt 25, V23) `audit_log.company_id` (composite FK): the company of the change (AuditTrail rows = the user's current company; an access = its company); NULL = tenant-level (users, roles, TENANT_UPDATE, an access moved between two companies). The journal shows an owner every row; anyone else the rows of the companies where one of their roles has `platform.audit.view`, and the tenant-level rows only with `platform.audit.view` in EVERY active company. Old rows back-filled by V23 |
| Audit journal | `platform.AuditTrail` (public API) writes one `audit_log` row in the caller's transaction, never a secret: `PRICE_CHANGE` (per cell old → new), `PRODUCT_COST_FIELDS` (TVA rate, base unit, lots / expiry), `PACKAGING_QTY_CHANGE`, `CUSTOMER_CREDIT_TERMS` (credit limit, price level), `COMPANY_SETTINGS` (changed fields), `IMPORT_*` (type, file, counts), `SALES_ / PURCHASE_VALIDATE` / `_CANCEL` (number, totals), `PURCHASE_ORDER_CLOSE`, `TRANSFER_VALIDATE / _CANCEL`, `COUNT_VALIDATE`, `PAYMENT_CANCEL / _BOUNCE`, `CASH_SESSION_OPEN / _CLOSE` (difference), plus the user / role / tenant rows of prompt 22. Screen « Paramètres > Journal d'audit » (`platform.audit.view`): filters user, entity, id, action, period; detail old → new; column « Société » (see « Audit per company ») |
| Optimistic locking | `version BIGINT` (V22) on draft documents (sales, purchases, transfers, counts, payments), products (the price grid is part of the product's version), customers, suppliers, company. The detail returns it, a PUT must send it (400 without), the row is locked and a different value → 409 `STALE_VERSION` (`currentVersion`); every save / validation / cancellation adds 1. The screens ask « Ce document a été modifié par quelqu'un d'autre : recharger ? » |

### Group 2 — Master data (`backend/src/main/resources/db/migration/V2__master_data.sql`)

| Topic | Decision |
|---|---|
| Tables | `tax_rate`, `unit`, `product_family`, `product`, `product_packaging`, `price_level`, `product_price`, `customer`, `supplier` |
| Ownership | Per company: `company_id` on every table; composite foreign keys `(company_id, x_id)` block links across companies |
| Price levels | Flexible: `price_level` + `product_price`; default levels Gros / Demi-gros / Détail created by the app |
| Units | One base unit per product + packagings (carton, palette…) with a conversion quantity; stock is always kept in the base unit |
| Prices | Stored HT (excluding tax); TTC is always computed, never stored |
| Customers / suppliers | Separate tables |
| Seed data | Default TVA rates (19 / 9 / 0), units and price levels are created by the app when a company is created, not by migration |
| Customer debt | Never stored; computed from invoices and payments (Group 6) |

### Group 3 — Sales (`backend/src/main/resources/db/migration/V4__sales.sql`)

| Topic | Decision |
|---|---|
| Tables | `stamp_duty_bracket`, `sales_document`, `sales_document_line`, `sales_invoice_delivery` |
| One document table | `sales_document` holds proforma, BL, invoice and credit note, told apart by `doc_type` (`PROFORMA`, `DELIVERY`, `INVOICE`, `CREDIT_NOTE`) |
| Two sales paths | (1) BL → invoice: one invoice groups several BLs of the same customer (`sales_invoice_delivery`, a BL can be invoiced only once). (2) Direct invoice. Stock leaves exactly once: with the BL, or with the direct invoice (`moves_stock = true`); an invoice created from BLs has `moves_stock = false`. A proforma never moves stock |
| Discounts | Line discount % + one global discount % on the document |
| Counter sale | A direct invoice, paid immediately (`is_counter_sale = true`), for a default customer "Client comptoir" |
| Snapshot | At validation the customer data (name, address, wilaya, RC/NIF/NIS/AI, tax regime, TVA exemption) and our company's tax regime (`company_tax_regime`, V14) are copied onto the document; lines keep description, unit price HT and TVA rate, and `description_ar` (the product's Arabic name, V15: set at save, taken again at validation; a line copied from another document's line keeps that line's; Arabic documents print it, else the French description; same column on purchase lines). Later changes to the customer, the company or the product never alter a validated document. Printed documents use these snapshot columns, never the live master data |
| Life cycle | `DRAFT` → `VALIDATED` → `CANCELLED`. Only proforma and BL can be cancelled (reason required); an invoice is never cancelled, it is corrected by a credit note (`source_document_id` required) |
| Numbering | The legal number is assigned at validation, from `document_sequence`, inside the validating transaction; drafts have no number |
| Stamp duty | Brackets in `stamp_duty_bracket`, entered by the company from the current Loi de Finances (never hard-coded); applied only on an `INVOICE` paid in `CASH` |
| Quantities | A line is in the chosen packaging (`quantity`) and also stores `qty_base` (base unit, used by stock); `unit_cost` keeps the CMUP at validation for margin reports |

**Totals calculation rules** (computed by the application, to be confirmed by the accountant):

```
line total HT = round(qty x unit price HT x (1 - line discount %), 2)
subtotal HT = sum of line totals; global discount = round(subtotal x global %, 2); total HT = subtotal - global discount
TVA per rate = round(HT base of that rate after global discount x rate, 2), summed;
  0 if customer TVA-exempt or IFU, or company IFU
stamp duty only on INVOICE paid CASH, from stamp_duty_bracket; total TTC = total HT + TVA + stamp duty
(to be confirmed by the accountant)
```

**Stored TVA breakdown** (V21): at validation the calculator's per-rate result (base HT after the global discount, TVA)
is stored in `sales_document_tax` / `purchase_document_tax`, one row per rate, never changed (Σ base = total HT, Σ TVA
= total TVA). PDFs, the journals and the TVA summary read these rows, never recompute. Documents validated before V21
were back-filled by the migration with the same rule (largest remainder, round per rate).

Precisions where the rule above is silent (implemented in `shared.totals.DocumentTotals`, shared by sales and purchases;
to be confirmed by the accountant):

```
rounding: HALF_UP to 2 decimals, only at the points above (line total, global discount, TVA per rate)
HT base of a rate after global discount = line totals of that rate - their share of the global discount;
  shares in proportion to the line totals, to the cent ("largest remainder": cut down to the cent, the missing
  cents go to the largest remainders), so the bases always add up to total HT
stamp duty from brackets: base = total HT + TVA; the bracket with from <= base < to (no "to" = no upper limit);
  duty = max(round(base x rate %, 2), bracket minimum); 0 if no bracket matches or the base is 0
purchases: no TVA exemption (the supplier's TVA is on its bill); stamp duty = the amount typed from the bill
```

**Sales rules** (decided with the sales step, prompt 17; implemented in `sales.document`):

| Topic | Rule |
|---|---|
| Default price | A line without unit price takes the customer's price level price (lookup rules: packaging price, else base price x qty per package, else none → `PRICE_NOT_DEFINED`), or the source line's price (proforma → BL / invoice, invoice → credit note) |
| Price control | Without `sales.price_override`: unit price = level price (`PRICE_CHANGE_NOT_ALLOWED`), each line discount and the global discount <= `company.max_discount_pct` (`DISCOUNT_EXCEEDS_MAX`). With it: free. Checked at save (saving user) and again at validation (validating user). Credit notes are not price-controlled; returned lines keep the invoiced price unless the user has `sales.price_override` |
| Proforma prices honoured | A line of a BL / direct invoice whose source is a line of a VALIDATED proforma may keep that line's unit price AND discount (both unchanged) for a user without `sales.price_override`, even if the level price changed or the discount is above the maximum (the customer was promised them). Changing either one = the normal price control. The document's global discount is honoured the same way (kept unchanged = allowed, changed = normal rule) (prompt 19) |
| Proforma converted once | A validated proforma gives at most one BL / direct invoice (`PROFORMA_ALREADY_CONVERTED`, with the documents made from it), unless every document made from it is cancelled (a draft blocks until it is deleted). Checked at save and again at validation under the proforma's lock |
| Below cost | At validation of a BL or direct invoice, per line: net HT per base unit (line total - its share of the global discount, / qty_base) < current CMUP. With `masterdata.cost.view`: `BELOW_COST_CONFIRMATION_REQUIRED` (lines, price, cost, margin) unless `acceptBelowCost`; without: `BELOW_COST_NOT_ALLOWED` (products only, never the cost). CMUP 0 (never received) = not checked |
| Credit limit | At validation of a BL or a DIRECT invoice (the documents that let goods leave): exposure = customer balance (Group 6 formula) + validated BLs not on a validated invoice (TTC) + this document's TTC; refused (`CREDIT_LIMIT_EXCEEDED`) when the customer has a limit and exposure > limit. A user with `sales.credit_override` may go over it only after an explicit confirmation: without `acceptCreditLimitOverride: true` the answer is `CREDIT_LIMIT_CONFIRMATION_REQUIRED` (same numbers). The same numbers are shown by `GET /api/sales/customers/{id}/exposure` (balance parts, open deliveries, limit, available). An invoice made from BLs is NOT checked (its goods are already out and were checked with the BLs; refusing it would not lower the risk). Proformas and credit notes are never checked. COMPTOIR is never limited |
| Lots | A BL / direct invoice line of a tracked product without lot gets its lots FEFO at validation (expired lots never), split into one line per lot if needed; not enough non-expired stock → `INSUFFICIENT_STOCK`. No goods leave from an expired lot (expiry before today, Algiers), typed by the user or not: `EXPIRED_LOT` (lot + expiry) at validation |
| Invoice from BLs | Lines copied with their lot and cost; global discount = the BLs' one (if they differ, the user must give it) |
| Stamp duty brackets | The active brackets with the latest `valid_from` on or before the document date; none → duty 0 and the document says `stampDutyNoBracket` |
| Credit note return | Goods come back with `SALE_RETURN_IN` at the unit cost of the original sale line (to be confirmed by the accountant). No depot given = the invoice's depot |
| Credit note amount | A FINANCIAL credit note (no goods back): TTC <= invoice TTC − the TTC of the invoice's validated credit notes (both kinds), else `CREDIT_EXCEEDS_INVOICE`; checked at save and at validation under the invoice's lock |
| Counter sale | One request creates AND validates a direct invoice (`sales.counter` only): COMPTOIR and CASH by default, same price / below-cost / stock rules |

### Group 4 — Purchases (`backend/src/main/resources/db/migration/V6__purchases.sql`)

| Topic | Decision |
|---|---|
| Tables | `purchase_document`, `purchase_document_line`, `purchase_invoice_receipt`, `purchase_landed_cost` |
| Mirrors sales | Same structure, naming, composite FKs, RLS, snapshot and numbering rules as Group 3. One document table told apart by `doc_type`: `ORDER` → `RECEIPT` → `INVOICE` → `CREDIT_NOTE`. No price level, no counter sale; `supplier_*` snapshot has no tax regime / TVA exemption |
| Orders | Optional. A reception line points to its order line (`source_line_id`); receptions can be partial. The quantity remaining to receive is computed (ordered − sum received), never stored. An `ORDER` never moves stock |
| Closing an order | A PARTLY received order can be « soldée » (V22, `closed_at` / `closed_by` / `close_reason`, reason required, `purchases.cancel`): it stays VALIDATED, its reception status is `CLOSED`, nothing remains to receive and no reception can use it any more (`ORDER_CLOSED`, also a draft made before). Nothing received → cancel it instead (`ORDER_NOT_PARTLY_RECEIVED`) |
| Two purchase paths | (1) Receipt → invoice: one supplier invoice groups several receipts (`purchase_invoice_receipt`, a receipt can be invoiced only once). (2) Direct invoice. Stock enters exactly once: with the receipt, or with the direct invoice (`moves_stock = true`); an invoice created from receipts has `moves_stock = false` |
| Supplier invoice | `supplier_invoice_number` (+ date) is required to validate an `INVOICE` or `CREDIT_NOTE` and is unique per company + supplier + doc type, so the same supplier bill can't be entered twice. Our own legal `number` still comes from `document_sequence` |
| Stamp duty | Copied from the supplier's invoice into `stamp_duty`, never computed |
| Life cycle | `DRAFT` → `VALIDATED` → `CANCELLED`. Only orders and receptions can be cancelled (reason required); an invoice is corrected by a credit note (`source_document_id` required) |
| Tax regime snapshot | `company_tax_regime` (NORMAL / IFU) is copied at validation; it decides whether purchase TVA is part of the cost |
| Landed costs | `purchase_landed_cost`: extra costs (transport, unloading, customs) with an optional transporter (`supplier_id`). The app spreads them over the document lines by value (default) or by quantity into `landed_cost_amount`; the sum is `landed_cost_total`. Only allowed on documents that move stock (application rule) |

**Unit cost rule** (computed by the application into `purchase_document_line.unit_cost`, per base unit; to be confirmed by the accountant):

```
global discount share of a line = the document's global discount amount spread over the lines in proportion to
  their line totals HT, to the cent (largest remainder, the shares add up to the discount exactly)
net HT of a line = line total HT - its global discount share                          (the discount lowers the cost)
NORMAL regime: unit cost = (net HT + landed cost amount) / qty_base             (TVA is recoverable, not a cost)
IFU regime:    unit cost = (net HT + line TVA + landed cost amount) / qty_base  (TVA is not recoverable, so it is a cost)
line TVA = round(net HT x rate, 2); unit cost rounded HALF_UP to 4 decimals
landed costs: each one spread by its own method, VALUE (line totals HT; by quantity if they are all 0) or
QUANTITY (qty_base), to the cent, the parts add up to the cost exactly
```

Worked example (tested in `PurchaseCostRulesIntegrationTests`): A 10 × 100.00 = 1000.00, B 30 × 50.00 = 1500.00,
subtotal 2500.00, global discount 5 % = 125.00 → shares A 125 × 1000 / 2500 = 50.00, B 75.00; transport 200.00 by
value → A 80.00, B 120.00. Unit cost A = (1000.00 − 50.00 + 80.00) / 10 = **103.0000**, B = (1500.00 − 75.00 + 120.00)
/ 30 = **51.5000**. IFU company, A alone with 5 %: net 950.00, TVA 180.50 → (950.00 + 180.50) / 10 = **113.0500**.

**Return cost rule** (goods sent back to the supplier with a `CREDIT_NOTE`, `moves_stock = true`; to be confirmed by
the accountant):

```
the goods leave at the CMUP of that moment (PURCHASE_RETURN_OUT, unit_cost = current CMUP), the CMUP does not change;
the credit note line keeps that cost in unit_cost. The credit note amount is the supplier's price; the difference
between that amount and the CMUP value is a result effect (v2.0 accounting).
returned quantity per invoice line <= invoiced quantity - earlier validated returns (base unit)
```

### Group 5 — Stock (`backend/src/main/resources/db/migration/V7__stock.sql`)

| Topic | Decision |
|---|---|
| Tables | `stock_lot`, `stock_transfer`, `stock_transfer_line`, `inventory_count`, `inventory_count_line`, `stock_move`, `stock_level`; `lot_id` added to `sales_document_line` and `purchase_document_line`; `allow_negative_stock` added to `company` |
| Ledger + balance | `stock_move` is the ledger (one signed row per quantity in/out, base unit: + in, − out). `stock_level` is the balance per depot + product + lot, kept in sync by a trigger on `stock_move`; it always equals the sum of the moves. Java only reads `stock_level` |
| Insert-only | Moves are never updated or deleted (a trigger blocks it); a mistake is corrected by a reversal move (`reversal_of_move_id`, a move is reversed at most once). A reversal keeps the original's depot, product, lot, `move_type` and source line, with the opposite quantity (trigger, V10 + V20) |
| Move source | Every move points to exactly one document line: sales, purchase, transfer or inventory line |
| Negative stock | Company setting `company.allow_negative_stock`, default `false` (blocked). Enforced by the trigger: an OUT move that leaves a level below 0 fails with `INSUFFICIENT_STOCK`. The row lock taken by the trigger's upsert serializes concurrent moves on the same depot + product + lot |
| Transfers | One step: at validation each line creates 2 moves (`TRANSFER_OUT` from the source depot, `TRANSFER_IN` to the target depot). No amounts, no currency. Life cycle `DRAFT` → `VALIDATED` → `CANCELLED` (reason required) |
| Inventory counts | `kind` = `INITIAL` (opening stock, with its cost) or `COUNT`. `expected_qty` = system quantity frozen at validation; `difference` = counted − expected, computed by the database. Life cycle `DRAFT` → `VALIDATED` only: a wrong count is corrected by a new count. No currency |
| Opening stock | An `inventory_count` of kind `INITIAL`; its lines create `INITIAL_IN` moves at their `unit_cost` |
| Lots | `stock_lot` (lot number + expiry date) per product; FEFO suggestion (first expired, first out) by the application. A lot always belongs to the line's product (composite FK) |
| Reservation | No stock reservation in v1 |
| Depot access | Stock VIEWS (levels, stock card, valuation, FEFO, lots of a depot) show every depot of the company on purpose (a salesperson checks the stock elsewhere). DOCUMENTS (purchases, transfers, counts, sales) are restricted to the user's depots (`user_access`): another depot's document is "not found", using another depot is refused |

**CMUP rule** (weighted average cost, per company, stored in `product.cost_price`, updated by the stock module on each IN move; to be confirmed by the accountant):

```
new CMUP = (stock before x old CMUP + qty in x unit cost) / (stock before + qty in)
stock before = quantity of the product in ALL depots of the company, before the move
if stock before <= 0 then new CMUP = unit cost
OUT moves carry the CMUP of that moment in stock_move.unit_cost
TRANSFER_IN / TRANSFER_OUT and ADJUSTMENT_* moves carry the current CMUP; they never change it
the product row is locked (SELECT ... FOR UPDATE) while "stock before" and the CMUP are read and written,
so two receptions of the same product at the same moment are computed one after the other
```

**CMUP when an IN move is cancelled** (reception cancelled: exact reversal row; to be confirmed by the accountant):

```
new CMUP = (stock x CMUP - qty x cost) / (stock - qty)     when stock - qty > 0
otherwise (nothing left), or if the result would be negative: the current CMUP is kept
stock = all depots of the company before the reversal; qty / cost = those of the cancelled IN move
the reversal is refused with INSUFFICIENT_STOCK if the goods already left (e.g. sold)
```

Lots: a product with `track_lots` or `track_expiry` needs a lot on every stock line (the lot carries the expiry date,
so expiry tracking needs a lot too); `track_expiry` also needs the expiry date. The same lot number of a product is one
lot (typed again = found); another expiry for an existing lot is refused.

### Group 6 — Payments (`backend/src/main/resources/db/migration/V8__payments.sql`)

| Topic | Decision |
|---|---|
| Tables | `treasury_account`, `opening_balance`, `payment`, `payment_allocation`, `treasury_movement`, `cash_session` |
| Payment | One table for money received (`direction = IN`) and paid (`OUT`), for exactly one partner (customer or supplier). Methods `CASH`, `CHEQUE`, `TRAITE`, `TRANSFER`, `CARD`; amount always > 0. Life cycle `DRAFT` → `VALIDATED` → `CANCELLED` (reason required); gapless number at validation; only drafts can be deleted |
| Allocations | `payment_allocation` splits a payment over the invoices it pays: one payment → several invoices (and an invoice can be paid by several payments). A target is a validated `INVOICE` of the same partner, or the partner's opening balance (application rule). The unallocated part of a payment is an advance |
| Cheques / traites | Reduce the debt immediately, as soon as the payment is `VALIDATED`. Life cycle `instrument_status`: `IN_HAND` → `DEPOSITED` → `CLEARED` / `BOUNCED` (`bounced_at` + `bounce_reason` required). The money reaches the bank account only at `CLEARED`. A bounced payment stops counting (the debt comes back by computation) |
| Treasury accounts | `treasury_account` = cash box (`CASH`, normally linked to a depot), `BANK` or `CCP`; master data with `active` flag and its own `currency` |
| Treasury ledger | `treasury_movement`: one signed row per amount in/out of an account (+ in, − out). Insert-only (trigger blocks UPDATE/DELETE); corrected by a reversal row (`reversal_of_movement_id`, at most once; same account, kind and payment, opposite amount, never a transfer leg: trigger V10 + V20). `PAYMENT_IN` / `PAYMENT_OUT` point to their payment; account-to-account transfers are a `TRANSFER_OUT` + a `TRANSFER_IN`, linked by `transfer_counterpart_id` (set on the second leg inserted, pointing to the first; unique; opposite amounts, two different accounts: trigger V20) |
| Cash sessions | `cash_session`: open with the cash found in the box, close with `expected_amount` (frozen by the app) and `counted_amount`; `difference` = counted − expected, computed by the database. At most one `OPEN` session per account. A movement made during a session points to it (`treasury_movement.cash_session_id`), so `expected_amount` = opening amount + the session's movements |
| Opening balances | `opening_balance`: the starting debt (solde initial) of a customer or supplier, one per partner. Positive = the partner owes / is owed this amount at the start. Payments can be allocated to it |
| Balances | Never stored: always computed with the formulas below |

**Computed values** (by the application, never stored):

```
invoice remaining = invoice TTC - its validated credit notes - allocations of validated, not bounced payments
customer balance = opening balance + validated invoices - validated credit notes - validated, not bounced, not cancelled payments
                   + validated, not bounced, not cancelled refunds OUT to the customer
supplier balance = opening balance + validated supplier invoices - validated supplier credit notes - validated, not bounced, not cancelled payments OUT
                   + validated, not bounced, not cancelled refunds IN from the supplier
customer advance = payment amount - sum of its allocations - counting refunds of it
treasury balance = sum of the account's treasury movements
statement: a REFUND line (+, its date); aging: an invoice's remaining + the refunds on its credit notes, advances net of
refunds, a refund of an advance whose payment no longer counts is owed again (from the refund date)
```

**Payments rules** (decided with the payments step, prompt 20; implemented in `payments.*`):

| Topic | Rule |
|---|---|
| Direction | IN = from a customer (`payments.receive`), OUT = to a supplier (`payments.pay`). Numbers `RC-` (PAYMENT_IN) / `DC-` (PAYMENT_OUT) at validation |
| Method and account | CASH → a cash box (`CASH` account), its movement in the OPEN cash session of that box (else `NO_OPEN_CASH_SESSION`); TRANSFER / CARD → a BANK / CCP account, movement at validation; CHEQUE / TRAITE → number + bank required (TRAITE: due date too), `IN_HAND`, no movement until CLEARED |
| Cheque / traite life | received: IN_HAND → deposit (one or many, on a BANK / CCP account) → DEPOSITED → clear (PAYMENT_IN) → CLEARED; paid: IN_HAND → clear (PAYMENT_OUT) → CLEARED; any → BOUNCED (reason; a CLEARED one gets a reversal movement). `deposited_at` / `cleared_at` (V16) |
| Allocations | Targets: validated invoices of the same partner and its opening balance. Each <= what remains to pay (checked under a lock on the invoice / opening balance row), all <= payment amount (V10 trigger). "Auto-allocate" = oldest due first (an opening balance's due date = its balance date). A draft's allocations count for nothing and are checked again at validation. Allocate / unallocate later only on a counting payment |
| Cancel | Validated payment, reason, `payments.cancel`; the money that moved goes back by a reversal (a cash box: in the session open now); a bounced one can't be cancelled (it already counts for nothing) |
| Invoice paid status | `UNPAID` / `PARTIAL` / `PAID` from the remaining (formula above), shown on sales and supplier invoices; `shared.totals.InvoiceSettlement` |
| Cash sessions | One OPEN per cash box; close: expected = opening amount + the session's movements, `difference` by the database; report = movements by kind + counter sales paid in cash |
| Cash box = real cash | (prompt 21, V17; to be confirmed by the accountant) The balance of a CASH account (sum of its movements) is the cash in the box. Opening proposes the balance as opening amount; another amount typed writes an OTHER_IN / OTHER_OUT « Écart de caisse (ouverture) » of the gap; closing with a difference writes « Écart de caisse (clôture) » (= counted − expected), so the balance equals the counted cash. Both adjustments are linked to the session (`cash_session.opening_movement_id` / `closing_movement_id`), are not part of the expected amount nor of the report totals, and can't be cancelled |
| Cash never below 0 | Every movement taking money out of a CASH account (expense, other out, transfer out, payment out, reversal of money received) is refused with `INSUFFICIENT_CASH` when the balance is smaller (account row locked while checking). Bank / CCP accounts are not checked |
| Cancel a movement | An EXPENSE / OTHER_IN / OTHER_OUT gets its exact reversal, a transfer the reversal of BOTH legs (reason, `treasury.edit`); on a cash box only while the session it belongs to is still open (`CASH_SESSION_CLOSED`). Payments are cancelled through the payment |
| Counter sale credit check | Only when sold « à terme » (TERM): paid at once (cash, cheque, card, transfer) it creates no new debt |
| Payment snapshot | At validation the partner's name, address, wilaya, RC, NIF, NIS, AI are copied onto the payment (V17, like the documents' snapshot); the receipt prints them. Payments validated before V17 got the partner data of the migration day |
| Counter sale | CASH: the depot's cash box with an open session; CARD / TRANSFER: the given account, else the only active BANK / CCP; CHEQUE: number + bank in the request; TERM: no payment |
| Statement | Lines: opening balance, invoices, credit notes, payments (also those later cancelled / bounced), BOUNCE (+, on its date), CANCELLATION (+, on its date); without a date range the closing balance = the customer balance formula = the credit exposure |
| Aging | Remaining of each invoice (and of the opening balance) by days past due at `asOf`: not due, 0-30, 31-60, 61-90, over 90; advances and over-paid amounts are "credits" outside the buckets; balance = due - credits |
| Opening balances | CRUD (`treasury.edit`), one per partner, never below what counting payments allocated to it, not deleted once allocated; also by the customer / supplier import ("Solde initial", "Date solde initial"; 0 = removed) |
| Refunds | (prompt 24, V22) A payment OUT to a customer / IN from a supplier (permissions by direction: OUT = `payments.pay`, IN = `payments.receive`; numbers DC- / RC-). Allocated, entirely (`REFUND_NOT_ALLOCATED`), to a validated CREDIT_NOTE of the partner (`creditNoteId`) or to the advance of one of its payments (`refundedPaymentId`, column `payment_allocation.refunded_payment_id`). Refundable: credit note = min(its TTC − refunds on it, over-payment of its invoice − refunds on all its credit notes); advance = amount − allocations − refunds on it. Its allocations are fixed once validated (`REFUND_ALLOCATIONS_FIXED`); a payment with counting refunds can't be cancelled (`PAYMENT_HAS_REFUNDS`). `GET /payments/refund-items` lists what can be paid back |

## Pending hardening (database security step, before the Java code)

- [x] Create a dedicated app database role (NOSUPERUSER, NOBYPASSRLS); the app connects with it, migrations keep the owner role.
- [x] Real RLS test as the app role: tenant 1 must not see or write tenant 2 rows.
- [x] App role gets no INSERT/UPDATE/DELETE on stock_level; the stock_move trigger function becomes SECURITY DEFINER with a fixed search_path.
- [x] No TRUNCATE for the app role on any table.
- [x] Trigger: a reversal move must match its original (same depot, product, lot; opposite quantity).
- [x] SECURITY DEFINER login lookup function (find app_user by phone/email before the tenant is known).
- [x] Java rule: insert a document's stock moves sorted by product_id, then lot_id (avoids deadlocks). Done in
   `stock.StockLedger` (record and reverse), the only writer of stock_move.
- [x] Trigger: allocations of a payment must never exceed its amount. "Never exceed the invoice remaining" stays an application rule (checked by Java, not by the database).
- [x] Platform admin path to create tenants/companies (V12): onboarding CLI (`onboard-tenant`) connects as the owner
   role and runs `SET LOCAL ROLE erp_admin` (NOLOGIN, no superuser, NOBYPASSRLS, SELECT + INSERT only on the tables
   it fills). The tenant row is created only by the SECURITY DEFINER function `platform_create_tenant()` (EXECUTE:
   erp_admin only), which also sets `app.tenant_id` to the new tenant for the transaction; every other row is then
   inserted under normal RLS. Works with a non-superuser owner (policy `platform_create_tenant` FOR INSERT on
   tenant for the owner). Still to test there: the owner can `SET ROLE erp_admin` (V12 grants it WITH SET TRUE).
- [x] Deployment: a prod Spring profile without any default credentials (startup must fail if env vars are missing);
   production owner role with CREATEROLE but not superuser; re-test owner_login_lookup there. Done in prompt 25:
   `application-prod.yaml` + `shared.config.ProductionSettingsCheck` (one clear list of every missing / dev value);
   `deploy/postgres-init/10-erp-roles.sh` creates `erp_owner` (NOSUPERUSER, CREATEROLE, owns the database) and
   `erp_backup`; `NonSuperuserOwnerProductionTests` runs V1..latest, afterMigrate, the owner_login_lookup /
   owner_login_update / platform_create_tenant policies, the CLIs and login as in production: no fix was needed.
- [x] Reversal rows must keep the original's move_type / kind and source; transfer legs must be TRANSFER_OUT/TRANSFER_IN,
   opposite amounts, different accounts. Done in V20 (the two `*_check_reversal` trigger functions).
- [x] User management: when roles/access of a user change, invalidate that user's sessions (by principal_name).
   Done in prompt 22 (`platform.auth.UserSessions`, called after the commit): accesses, owner flag, deactivation,
   password reset, and a role's permission change (every user of that role).
- [x] Deployment: Secure cookies (prod profile, forward headers behind Nginx), Nginx rate limit on /api/auth/login.
   Done in prompt 25 with Caddy instead of Nginx: SESSION and XSRF-TOKEN Secure (+ HttpOnly / SameSite=Lax),
   `server.forward-headers-strategy: native` trusting X-Forwarded-* from Caddy's fixed IP only; the rate limit is in the
   app (`platform.auth.LoginRateLimiter`, no dependency): 10 FAILED logins / 5 min per client IP and per login → 429
   TOO_MANY_ATTEMPTS + Retry-After (only failures count: a shop's cashiers share one public IP).
- [x] Numbering: create next year's document_sequence rows on demand; public DocumentType enum in platform
   (`platform.DocumentNumbering` + `platform.DocumentType`; prefix of the new year derived from the previous one).
- [x] Import performance: measure 20 000 products; if too slow, batch inserts (JdbcClient) or an async import job. Done in
   prompt 24: 151 s row by row → 6 s with JdbcClient multi-row inserts (`ProductImporter`, report 24).
- [x] audit_log rows for price changes, imports and other important changes (who, when, old -> new). Done in prompt 24
   (`platform.AuditTrail`, Group 1 « Audit journal ») + the « Journal d'audit » screen.
- [x] A settings view permission (e.g. platform.settings.view) so a Gérant can read company info. Done in V22.
- [x] Optimistic locking (version column) on price grid and draft documents: today the last save wins. Done in V22
   (Group 1 « Optimistic locking »).
- [x] Close the remaining quantity of a partly received order. Done in V22 (Group 4 « Closing an order »).
- [x] Refunds: pay back a customer advance (OUT to a customer) / receive a supplier refund. Done in prompt 24 (Group 6
   « Refunds »).
- [x] Credit note on an already paid invoice: customer credit handling and refund. Done in prompt 24 (refund allocated to
   the credit note).
- [x] Counter sale records its payment and cash movement in the open cash session (phase F). Done in prompt 20:
   `sales.CounterSalePayments` (interface owned by sales, implemented by payments) creates a validated payment IN
   allocated to the invoice + its movement, in the counter-sale transaction (NO_OPEN_CASH_SESSION rolls everything back).

## v1.1 backlog (after pilot feedback)

Not done now on purpose: decided after the first client's feedback (moved from Pending hardening in prompt 24).

- [ ] Cost adjustment when the supplier invoice price differs from the reception.
- [ ] Minimum stock per depot (today per product).
- [ ] Refresh a user's depot list and permissions without a new login (user management; today the sessions end).

## Accountant checklist

Every rule written above as "to be confirmed by the accountant", with the question to ask (in French, as asked).
Tick a line when the accountant has answered, and change the rule above if needed.

- [ ] **Totals of a document** (Group 3): « Le total HT de chaque ligne est arrondi au centime, puis la remise globale
  est appliquée sur le total : est-ce la bonne méthode ? »
- [ ] **TVA per rate** (Group 3): « La TVA est-elle calculée une fois par taux (sur le total HT du taux après remise
  globale), et non ligne par ligne ? »
- [ ] **Global discount spread over the rates** (Group 3): « La remise globale est répartie entre les taux de TVA au
  prorata des montants HT : est-ce accepté ? »
- [ ] **Stamp duty only on cash invoices** (Group 3): « Le droit de timbre s'applique-t-il seulement aux factures
  payées en espèces, sur le montant TTC ? »
- [ ] **Stamp duty brackets** (Group 3): « Le taux de la tranche s'applique-t-il à tout le montant, ou par tranches
  successives ? Quel est le minimum par facture ? »
- [ ] **Purchase cost of an IFU company includes TVA** (Group 4): « Pour une société à l'IFU, la TVA payée au fournisseur
  fait-elle partie du coût d'achat du stock ? »
- [ ] **Global discount lowers the purchase cost** (Group 4): « La remise globale d'une facture fournisseur diminue-t-elle
  le coût de revient de chaque article, au prorata de son montant ? »
- [ ] **Landed costs in the cost** (Group 4): « Les frais d'approche (transport, déchargement, douane) sont-ils répartis
  par valeur ou par quantité dans le coût de revient ? »
- [ ] **Return to supplier at CMUP** (Group 4): « Une marchandise retournée au fournisseur sort-elle au CMUP du jour,
  l'écart avec le prix de l'avoir étant un résultat ? »
- [ ] **CMUP formula** (Group 5): « Le CMUP est-il calculé sur le stock de tous les dépôts de la société, et recalculé à
  chaque entrée ? »
- [ ] **CMUP when a reception is cancelled** (Group 5): « Quand une réception est annulée, faut-il recalculer le CMUP
  en retirant cette entrée, ou garder le CMUP actuel ? »
- [ ] **Customer return at the original cost** (Group 3): « Une marchandise retournée par un client (avoir) rentre-t-elle
  en stock à son coût de sortie d'origine (le CMUP du jour de la vente) ? »
- [ ] **Invoice numbering per depot** (Group 1): « La numérotation des factures peut-elle avoir une série par dépôt
  (préfixe), ou doit-elle être unique pour toute la société ? »
- [ ] **Cash differences** (Group 6, prompt 21): « Quand le fond de caisse compté à l'ouverture ou les espèces comptées
  à la clôture diffèrent du solde théorique, nous enregistrons un mouvement « Écart de caisse » (entrée ou sortie) pour
  que le solde de la caisse soit toujours égal aux espèces réelles. Est-ce la bonne pratique ? Dans quel compte (SCF)
  ces écarts doivent-ils aller plus tard (charges / produits divers, compte d'attente, imputation au caissier) ? »
- [ ] **Écart de caisse: a dedicated movement type** (Group 6, prompt 22): today the « Écart de caisse » rows are
  OTHER_IN / OTHER_OUT movements, recognised only through the cash session's links (V17). « Pour la comptabilité
  (v2.0), faut-il un type de mouvement distinct pour les écarts de caisse (par exemple CASH_DIFFERENCE), afin de les
  imputer automatiquement à un compte précis, séparément des autres entrées / sorties diverses ? »
- [ ] **Check the legal mentions printed on invoices** (printing, texts in `printing.LegalMentions`): « Les mentions
  suivantes sont-elles exactes et suffisantes sur nos factures, en français et en arabe ? » — société à l'IFU :
  « Non assujetti à la TVA – régime de l'impôt forfaitaire unique (IFU) » ; client exonéré : « Client exonéré de TVA :
  vente en exonération de la TVA » ; client à l'IFU : « Client soumis au régime de l'IFU : TVA non facturée » ;
  « Mode de règlement » ; ligne « Droit de timbre » seulement si le timbre est > 0 ; avoir : « Avoir sur la facture
  N° … » ; montant en lettres : « Arrêtée la présente facture à la somme de : … dinars et … centimes » (et l'arabe
  « أوقفت هذه الفاتورة على مبلغ: … ») ; en-tête : raison sociale, forme juridique, adresse, téléphone, RC, NIF, NIS, AI,
  RIB / banque, capital social (printed when entered in Paramètres > Société). « Faut-il d'autres mentions ? »
- [ ] **Accountant exports** (Rapports > Export comptable, prompt 23): Check the export columns and the TVA summary
  against what the G50 and the annual customer statement need; tell us the format your software (PC Compta, Sage...)
  can import. « Les colonnes du journal des ventes, du journal des achats, du journal des encaissements /
  décaissements, de l'état de TVA du mois et de l'état clients annuel suffisent-elles pour remplir le G50 et l'état
  annuel des clients ? Quel format votre logiciel (PC Compta, Sage…) sait-il importer ? »

- [ ] **What the reports count as sales and purchases** (report 23 remark 1): « Le chiffre d'affaires des rapports =
  factures validées − avoirs validés, à la date du document ; les bons de livraison ne comptent pas (ils deviennent une
  vente avec leur facture). Les achats = factures fournisseurs − avoirs (les réceptions ne comptent pas). Est-ce
  correct ? »
- [ ] **TTC of the report screens without stamp duty** (report 23 remark 1): « Les écrans de rapports montrent un TTC
  « hors timbre » (HT + TVA) : le droit de timbre appartient à la facture, pas à un produit ; il figure dans les
  journaux et l'état annuel. Est-ce acceptable ? »
- [ ] **Deductible TVA by the document's regime snapshot** (report 23 remark 1): « La TVA déductible du mois ne compte
  que les factures d'achat validées pendant que la société était au régime NORMAL (régime copié sur chaque document) :
  est-ce la bonne règle ? »
- [ ] **« Dont échu » definition** (report 23 remark 1): « Une créance est « échue » quand sa date d'échéance est
  strictement passée (une facture qui échoit aujourd'hui n'est pas encore échue). Est-ce la bonne définition ? »
- [ ] **Annual customer statement uses the CURRENT customer identity** (report 23 remark 1): « L'état clients annuel
  reprend le NIF / RC / AI / adresse ACTUELS du client (les journaux reprennent ceux imprimés sur chaque facture). Faut-il
  plutôt ceux des factures ? »
- [ ] **Tax regime changed in the middle of a month** (report 23 remark 5): « Si la société passe du régime NORMAL à
  l'IFU (ou l'inverse) en cours de mois, le récapitulatif de TVA regarde le régime ACTUEL et affiche « la TVA ne
  s'applique pas » même pour les documents du début du mois. Comment faut-il déclarer ce mois-là ? »

## Arabic review (native speaker)

Every Arabic text was written by the developer tools, not by a native speaker. Before the first real client, an
Arabic-speaking accountant or translator checks the points below (tick a line when done, change the text where it is).

- [ ] **Screen texts**: every key of `frontend/src/i18n/ar.json` (menus, documents, sales, counter screen, settings,
  error messages `errors.*`). In particular the business words: proforma (فاتورة شكلية), bon de livraison (وصل التسليم),
  avoir (إشعار دائن), vente comptoir, encaisser, remise, plafond de crédit, droit de timbre (حق الطابع).
- [ ] **Legal mentions on the documents** (`printing.LegalMentions`, Arabic part): IFU company, TVA-exempt customer, IFU
  customer, « Mode de règlement », « Droit de timbre », « Avoir sur la facture N° », the amount-in-words sentences per
  document type (« أوقفت هذه الفاتورة على مبلغ: »…), the draft and cancelled watermarks (مسودة، ملغى) and notices.
- [ ] **Labels of the printed documents** (`printing.internal.PrintLabels`, Arabic part): column titles, totals,
  « Capital social » (رأس المال الاجتماعي), RC / NIF / NIS / AI names, ticket texts.
- [ ] **Amount in words, Arabic grammar** (`printing.AmountInWords.arabic`): today 101 is written « مائة وواحد دينار »
  and 1001 « ألف وواحد دينار » (simple form); the strict grammar may want « مائة دينار ودينار » / « ألف دينار ودينار »
  (report 18 remark 4). Also check the counted noun after 3–10 (دنانير), 11–99 (دينارا), 100+ (دينار), the duals
  (ديناران، مائتا دينار، ألفا دينار) and the centimes (سنتيم / سنتيما).
- [ ] **Arabic product names** (`product.name_ar`, entered by each client): printed on Arabic documents since V15.
- [ ] **Payments documents** (prompt 20, `printing.internal.PrintLabels` + `LegalMentions`): وصل تسديد (Reçu de paiement),
  سند صرف (Bon de décaissement), سفتجة (traite), كشف حساب الزبون / المورد (relevés), مدين / دائن / الرصيد, في المحفظة / مودع
  للتحصيل / محصل / غير مدفوع (cheque status), عدم الدفع (impayé), إلغاء التسديد, « أوقف هذا الوصل على مبلغ: », « أوقف سند الصرف
  هذا على مبلغ: », and the currency word دج (DA) now printed on every Arabic amount.

## 5. Non-code tasks

1. Find an expert-comptable to review TVA, timbre, invoice rules (and SCF for v2.0).
2. Collect official texts: current Loi de Finances (TVA, timbre rates), legal invoice requirements.
3. Interview 5–10 grossistes: current tools, pains, willingness to pay.
4. Legal status (auto-entrepreneur to start); verify Law 18-07 / ANPDP requirements before go-live.

## 6. Next phases

1. Database schema for v1.0, table by table (propose → confirm).
2. Project skeleton: Spring Boot + React + Docker Compose.
3. Build v1.0 module by module.

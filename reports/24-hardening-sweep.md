# 24 — Hardening sweep (V20, V21, V22)

Status: **all checks green → committed on `feature/hardening-sweep`, merged `--no-ff` into `main`, branch deleted.**
(Commit `b84e99c` "Hardening sweep: reversal integrity, stored TVA breakdown, optimistic locking, audit log, refunds,
import performance", merge `d57152d`.)

## Results in one table

| Check | Result |
|---|---|
| `.\mvnw -q compile` | exit 0 |
| `.\mvnw test` | **Tests run: 429, Failures: 0, Errors: 0, Skipped: 2 — BUILD SUCCESS** (419 before + 10 new; the 2 skipped are the opt-in performance tests `ReportsPerformanceTests` and the new `ImportPerformanceTests`) |
| `npm run lint` (oxlint) | **0 errors, 4 warnings**, all in `src/reports/ReportScreens.tsx` (`only-export-components`), a file this prompt did not touch (report 23 said 0 warnings: the oxlint installed now reports them) |
| `npm test` (vitest) | **28 files, 280 tests passed** (267 before + 13 new) |
| `npm run build` | OK, no big-bundle warning (largest chunk 403 kB, unchanged) |
| Import of 20 000 products | **commit 150.8 s → 6.0 s** (update 113.0 s → 23.0 s), details in item 7 |
| Live run (dev DB, backend jar + Vite proxy, Python urllib) | V20, V21, V22 applied in 0.57 s; the back-fill gave 8 TVA rows to the 5 + 3 validated demo documents, **0 documents whose rows differ from their totals**; stale PUT → **409 STALE_VERSION**; refund **REFUND line on the statement**, closing 0,00 = exposure 0,00; **audit screen lists both price changes** (null → 1000, 1000 → 1100). Servers stopped (8080 and 5173 free) |

**Three migrations: V20, V21, V22. No dependency added** (nothing new in `pom.xml` / `package.json`).

## Item by item

### 1. Reversal integrity trigger (V20)
- `stock_move_check_reversal()` (CREATE OR REPLACE, same trigger): besides V10's checks, a reversal must keep the
  original's **`move_type`** and its **source line** (sales / purchase / transfer / inventory line), else
  `INVALID_REVERSAL`.
- `treasury_movement_check_reversal()`: a reversal keeps the **kind** and the **payment**, and is never a transfer leg
  (`INVALID_TRANSFER`). A row with `transfer_counterpart_id` (the second leg) must be one `TRANSFER_OUT` + one
  `TRANSFER_IN`, **opposite amounts**, **two different accounts**, pointing to a first leg that is not a reversal and not
  already linked (`INVALID_TRANSFER`).
- The Java ledgers already wrote rows like this: nothing else changed.
- **Test** `stock/LedgerReversalIntegrityTests` (as erp_app, RLS on, ONE transaction, every expected failure in a
  SAVEPOINT, ROLLBACK at the end): reversal with another move_type / another source line / no source → refused; exact
  reversal accepted; treasury reversal with another kind / another payment / with a counterpart → refused; second legs
  with 40 instead of 50, the same account, two TRANSFER_OUT, an OTHER_IN, a counterpart already linked → refused; the
  correct leg accepted; after ROLLBACK the counts and the stock are unchanged.

### 2. Stored TVA breakdown (V21)
- Tables `sales_document_tax` / `purchase_document_tax` (document, `tax_rate_pct`, `base_ht`, `tva`, 4 audit columns,
  RLS, composite FKs, erp_app SELECT + INSERT only: rows never change).
- Written in the validating transaction from the **same calculator result** as the totals
  (`SalesValidationService`, `PurchaseValidationService` → `SalesTaxes` / `PurchaseTaxes`).
- Back-fill of every validated / cancelled document **in the migration, in SQL, with the calculator's rule**: line
  totals per rate, the stored global discount spread to the cent by largest remainder (10 decimals cut down with exact
  integer division like `Allocation`, ties: larger sum then smaller rate), TVA = round(base × rate, 2), 0 when the
  document had no TVA (exempt / IFU snapshots). NO FORCE / FORCE RLS like V13–V17.
- Used instead of recomputing: the document detail (so the **PDFs**, which print the detail's `taxes`), the **sales and
  purchase journals**, their per-rate columns (`taxRates`) and the **TVA summary** (it adds the journal up). A draft
  still computes its breakdown for the screen. The reports' per-LINE TVA shares (product / family reports) are unchanged.
- **Tests**
  - `sales/TaxBreakdownMigrationTests`: a throw-away database migrated to V20, **300 random sales invoices** (1–6
    lines over 19 / 9 / 0 %, line discounts, global discounts with odd cents, exempt / IFU customers, IFU company) and
    **100 purchase invoices**, totals computed by `DocumentTotals`, then migrated: **every document, rate by rate,
    equals `DocumentTotals.compute(...).taxes()`**, Σ base = total HT and Σ TVA = total TVA for every document, a draft
    has no row, RLS forced again, erp_app has no UPDATE / DELETE. (Also checks V22: see items 8 and 9.)
  - `payments/HardeningSweepIntegrationTests.theStoredTvaBreakdown…`: an invoice with 3 rates + 2,5 % global discount:
    stored rows = the detail's `taxes`, Σ = totals; **proof that the screens read the rows**: one stored TVA is changed
    by 1,00 (owner role) → the detail and the TVA summary move by exactly 1,00 (then restored); exempt customer → base
    20,00 / TVA 0,00; a purchase invoice → 2 rows; and for **every validated document of the whole test database**
    (all the other tests' too) Σ rows = totals, drafts have no rows.

### 3. Optimistic locking (V22)
- `version BIGINT NOT NULL DEFAULT 0` on `sales_document`, `purchase_document`, `stock_transfer`, `inventory_count`,
  `payment`, `product`, `customer`, `supplier`, `company`. Returned by every detail (the price grid returns the
  product's version).
- A PUT must send it (400 `VALIDATION_ERROR` on `version` without); the row is loaded **FOR UPDATE** (new
  `CompanyScopedRepository.findForUpdateByIdAndCompanyId`) and `shared.persistence.Versions.check` answers 409
  **`STALE_VERSION`** `{currentVersion}` when it differs. Each save, validation, cancellation, close, cheque step (and
  landed-cost change, and price grid save for the product) adds 1.
- **Why not Hibernate `@Version`**: it adds 1 only when the header row itself is flushed (a draft whose lines alone
  changed would keep its version) and at flush time, often after the answer was built. An explicit counter on a locked
  row is exact and is in the answer.
- Frontend: `api/staleVersion.ts`; `useDocumentEditor` (sales, purchases, transfers, counts) sends the newest version
  it saw; the payment editor, the side forms (`EntityDrawer.onReload`: products, customers, suppliers), the price grid
  and Société send it too. A 409 opens « **Ce document a été modifié par quelqu'un d'autre : recharger ?** » —
  « Recharger » loads the server's version and the form starts again from it.
- **Tests**: backend `everyFormIsProtectedByItsVersion` (for the 10 forms: PUT with the version read → 200 and +1; the
  same old version again → 409 with `currentVersion`; no version → 400; the grid save makes an open product form stale;
  a validated draft → STALE_VERSION for a screen still on it, NOT_DRAFT with the current version). Vitest: purchase draft
  PUT carries `version: 3`, 409 → dialog → reload shows the server's quantity again; payment draft (version 5) the same;
  Société; a side form (`onReload` called, the form starts again); helpers. The 52 existing backend PUTs now go through
  `Api.putCurrent` (reads the version with a GET of the same URL first).

### 4. audit_log rows and « Journal d'audit »
- `platform.AuditTrail` (new public API of the platform module) writes in the caller's transaction, never a secret.
  Rows added: `PRICE_CHANGE` (one row per grid save: « level / unit-or-packaging » old → new, null = no price),
  `PRODUCT_COST_FIELDS` (only the changed fields among TVA rate, base unit, lots, expiry), `PACKAGING_QTY_CHANGE`,
  `CUSTOMER_CREDIT_TERMS` (credit limit and price level, with the level name), `COMPANY_SETTINGS` (the changed fields),
  `IMPORT_PRODUCTS / _CUSTOMERS / _SUPPLIERS` (type, file name, rows, created, updated, new families),
  `SALES_VALIDATE / _CANCEL`, `PURCHASE_VALIDATE / _CANCEL`, `PURCHASE_ORDER_CLOSE`, `TRANSFER_VALIDATE / _CANCEL`,
  `COUNT_VALIDATE` (number, totals / lines), `PAYMENT_CANCEL`, `PAYMENT_BOUNCE`, `CASH_SESSION_OPEN` (balance, opening,
  gap) / `CASH_SESSION_CLOSE` (expected, counted, difference). Tenant updates were already written by the CLI.
- Screen: `GET /api/settings/audit?userId=&entityType=&entityId=&action=&from=&to=&page=&size=` and `/options`
  (`platform.audit.view`), page « Paramètres > Journal d'audit » (filters user, entity, id, action, period — default the
  current month; a row opens a drawer with every field before → after, nested values such as « prices › Gros / PCS »
  one line each). Index `audit_log (tenant_id, user_id, at)`.
- **Tests**: backend `importantChangesWriteAuditRowsShownByTheAuditJournal` (every row above with its old → new
  values, no `password_hash` / `bcrypt` / `temporaryPassword` / `session_id` in any value; the API: action / entity /
  user / date filters, size, options, Gérant 200, Caissier 403, another tenant sees nothing). Vitest: list, CLI row
  « Plateforme », action filter → `?action=PRICE_CHANGE&page=0&size=50`, drawer « prices › Gros / PCS » 100 → 120;
  helpers.

### 5. Refunds and customer credit (both BLUEPRINT items)
- A payment **OUT to a customer** or **IN from a supplier** = a refund (`Payment.isRefund()`; permission by direction:
  OUT = payments.pay, IN = payments.receive). Allocated, entirely (`REFUND_NOT_ALLOCATED` at validation), to:
  - a validated **credit note** of the partner (`creditNoteId`): refundable = min(CN TTC − refunds on it, over-payment
    of its invoice − refunds on all its credit notes). A credit note on an unpaid invoice has nothing to pay back;
  - the **advance** of one of its payments (`refundedPaymentId`, new column `payment_allocation.refunded_payment_id`):
    refundable = amount − allocations − refunds on it.
  `RefundTargets` computes and locks them; `GET /api/payments/refund-items` lists them. A validated refund's allocations
  are fixed (`REFUND_ALLOCATIONS_FIXED`); a payment with counting refunds can't be cancelled (`PAYMENT_HAS_REFUNDS`).
- Consistency: customer balance (exposure, credit limit check) **+ refunds**; statement line **REFUND** (+, also in the
  PDF « Remboursement / استرداد »), its cancellation / bounce the opposite line; aging: invoice remaining + refunds on its
  credit notes, advances net of refunds, a refund of an advance whose payment stopped counting is owed again. Same
  for suppliers. Payment detail: `refund`, `refunded`, `unallocated` net of refunds.
- Screens: « Rembourser un client » (Décaissements) / « Remboursement d'un fournisseur » (Encaissements) open
  `/app/payments/customer-refunds|supplier-refunds/new`; the allocation table lists credit notes (tag « Avoir ») and
  « Avance RC-… ».
- **Tests with numbers** (`payments/RefundIntegrationTests`, product 1 000 at 0 % TVA): I1 3 000 paid, CN1 500 → −500;
  advance P2 800 → **−1 300** (aging credits 1 300); refund R1 300 → CN1 → **−1 000** (statement REFUND debit 300);
  R2 800 → P2 → **−200** (P2 refunded 800, advances 0); refused: 300 more on CN1 (remaining 200), an invoice target, a
  payment IN on a credit note, an unallocated refund, cancelling P2, allocating R2, a Commercial (no payments.pay); I2
  2 000 + CN2 300 unpaid → CN2 not refundable, balance **1 500**; R1 cancelled → **1 200** (CANCELLATION credit 300);
  cash box 3 000. **Exposure = statement closing = aging balance at every step.** Supplier: invoice 2 000 paid, CN 400 →
  −400; supplier refund IN 400 by transfer → **0**, REFUND line (credit on a supplier account), nothing in the aging,
  bank −1 600. Vitest: the refund screen uses refund-items (never open-items) and sends
  `direction OUT, customerId 3, allocations [{creditNoteId 21, 300}, {refundedPaymentId 30, 800}]`.

### 6. Close the remaining quantity of a partly received order
- `POST /api/purchases/documents/{id}/close {reason}` (purchases.cancel), V22 `closed_at / closed_by / close_reason`
  (+ CHECKs). The order stays VALIDATED, its reception status becomes **`CLOSED` (« Soldée »)**, remaining = 0; a new
  reception draft or a draft made before is refused (`ORDER_CLOSED`); nothing received → `ORDER_NOT_PARTLY_RECEIVED`
  (cancel it instead). Audit row `PURCHASE_ORDER_CLOSE`.
- Screen: « Solder la commande » on a partly received order (reason dialog), tag « Soldée », notice « Commande soldée :
  … », no more « Réceptionner ».
- **Tests**: backend `theRemainingQuantityOfAPartlyReceivedOrderIsClosed` (all the cases above, stock 4 unchanged).
  Vitest: the button, the reason, the tag and notice, no more buttons.

### 7. Import performance (measured, then batched)
`masterdata/ImportPerformanceTests` (opt-in: `.\mvnw test -Dtest=ImportPerformanceTests -Dperf=true`): ONE CSV of
**20 000 products × 3 prices (Gros, Demi-gros, Détail) + 1 packaging with its barcode**, 20 families, 2 566 KB, through
the real HTTP chain (Testcontainers PostgreSQL 18, this PC):

| Step | Before (JPA, row by row) | After (JdbcClient, 1 000 rows per statement) |
|---|---|---|
| preview (checks only) | 3 120 ms | 2 103 ms |
| **commit, creating** | **150 762 ms** | **6 007 ms** |
| commit, `onExisting=update` | 112 995 ms | 22 991 ms |

151 s > 60 s, so `ProductImporter.apply` now writes with `INSERT … SELECT FROM unnest(arrays) RETURNING id, code`,
`UPDATE … FROM unnest(…)` (COALESCE = the old « non-empty cells only »), prices `INSERT … ON CONFLICT … DO UPDATE`, the
packaging inserted or its quantity / barcode changed. **Same validation (untouched), same all-or-nothing transaction,
audit columns filled** (created_* / updated_* = now + the importing user; version 1 / +1). The test checks 20 000
products, 60 000 prices, 20 000 packagings, 20 families, no NULL audit column, one `IMPORT_PRODUCTS` row; the 8
`ImportIntegrationTests` pass unchanged. New helper `SqlArrays.text`.

### 8. platform.settings.view
- New `Permission.SETTINGS_VIEW` (FR + AR descriptions). GET company info, logo, depots and stamp duty brackets accept
  `.view` or `.edit`; writes still need `.edit`. MANAGER defaults (`except(USERS_MANAGE, SETTINGS_EDIT)`) include it for
  new tenants; V22 grants it to the **OWNER and MANAGER** system roles of existing tenants by `system_code` (the prompt
  named MANAGER; OWNER is « everything » like in V13).
- Screens: the Société / Dépôts / Droit de timbre menu entries and routes need `.view` or `.edit`; Société is read-only
  without `.edit` (fields disabled, notice, no Enregistrer, no logo buttons); Dépôts and Droit de timbre already hid
  their write buttons without `.edit`.
- **Tests**: `SettingsIntegrationTests` / `PrintingIntegrationTests` (the Gérant now reads: 200; writes 403),
  `settingsViewAndTheCashJournalBoxes…`, `TaxBreakdownMigrationTests` (V22 grant: MANAGER + OWNER only). Vitest: read-only
  Société, menu.

### 9. user_access audit columns
V22 adds `created_at / created_by / updated_at / updated_by` (existing rows: migration time, no author);
`UserRepository.insertAccess / updateAccess` fill them with the manager. **Tests**: the migration test (columns filled
on an old row) and the audit test (an access added through the API has `created_by = updated_by = the owner`).

### 10. Journal de caisse with reports.finance
`GET /api/reports/cash-journal/accounts` (reports.finance): the cash boxes the user may see, archived ones too, only
`{id, code, name, active}`. The page uses it instead of `/treasury/accounts`. **Tests**: a user with only
reports.finance gets CAISSE (no balance) and the journal, `/treasury/accounts` stays 403, a Caissier 403; vitest: the page
calls the new endpoint and never `/treasury/…`.

### 11. Accountant checklist
Six new lines (with the question in French): sales = invoices − credit notes; report TTC without stamp duty;
deductible TVA by the document's regime snapshot; the « dont échu » definition; the annual statement uses the CURRENT
customer identity (report 23 remark 1); a regime change in the middle of a month (remark 5).

### 12. v1.1 backlog
New BLUEPRINT section « ## v1.1 backlog (after pilot feedback) »: cost adjustment when the supplier invoice price
differs, minimum stock per depot, refresh permissions without a new login (moved out of Pending hardening).

### 13. frontend/README.md
The Vite template text is replaced by a short README: how to run (with the backend), the check commands (test, watch,
lint, build, preview), where things are, a link to CLAUDE.md and BLUEPRINT.md.

BLUEPRINT also got the rules of items 1–6, 8 (Group 1 « Settings view », « Audit journal », « Optimistic locking »;
Group 3 « Stored TVA breakdown »; Group 4 « Closing an order »; Groups 5 / 6 reversal rules; Group 6 « Refunds » and the
balance formulas with refunds).

## What is left in Pending hardening
Only the two **deployment** items: a prod Spring profile without default credentials (+ CREATEROLE owner, re-test
owner_login_lookup), and Secure cookies / forward headers / Nginx rate limit on the login.

## Live run (dev database, through `http://localhost:5173/api`)
A new tenant « Smoke 24 » (id 11, owner 0550002424) was onboarded with the CLI for it: I don't know the demo owner's
password. Results: login 200; price grid 1 000 then 1 100; proforma PUT with version 0 → 200, again with 0 → **409
STALE_VERSION {currentVersion: 1}**; reception, invoice FA-2026-00001 (2 200), cash payment RC-2026-00001, credit note
AV-2026-00001 (300), refund-items `[CREDIT_NOTE AV-2026-00001 300]`, refund DC-2026-00001 → statement INVOICE 2 200 /
CREDIT_NOTE −300 / PAYMENT −2 200 / **REFUND +300**, closing 0,00 = exposure 0,00 (refunds 300); `/settings/audit?action=
PRICE_CHANGE` → 2 rows by « Smoke Owner » (null → 1000, 1000 → 1100); SPA `/app`, `/app/settings/audit`,
`/app/payments/customer-refunds/new` 200; anonymous audit 401.

**Dev data left behind**: tenant 11 « Smoke 24 » with its documents (the owner's password was printed in my terminal:
dev only). Suspend it with `update-tenant --tenant-id 11 --status SUSPENDED` if it is in the way.

I could not click through the screens in a real browser; jsdom tests, the build and the calls above cover them. To try:
1. Open the same draft (or product, customer, Société) in two windows, save in one, then in the other → « Ce document a
   été modifié par quelqu'un d'autre : recharger ? ».
2. Paramètres > Journal d'audit: change a price, open the row.
3. Décaissements > « Rembourser un client »: a customer with a credit note on a paid invoice.
4. A partly received order: « Solder la commande ».
5. Log in as a Gérant: Paramètres > Société is read-only.

## Things noticed but NOT fixed
1. **The audit journal is per tenant, not per company** (audit_log has no `company_id`): a Gérant of company A with
   platform.audit.view also sees company B's rows of the same tenant. A `company_id` column would need a decision.
2. **Lint warnings in `ReportScreens.tsx`** (4 × only-export-components), in a file I did not touch: the installed
   oxlint reports them now (report 23 had 0). Moving the 4 constants to their own file would fix it.
3. **The customer import still writes row by row** (JPA); only the product import was asked. 20 000 customers would be
   slow the same way.
4. **Refunds of an opening balance credit** (a negative solde initial) are not possible: only credit notes and advances
   were asked.
5. Receipts of a refund print as « Bon de décaissement » (OUT) / « Reçu de paiement » (IN) with the allocations' numbers
   (credit note, advance payment); a dedicated « Remboursement » title on the PDF was not asked.
6. The `noTva` column read by `SalesReports.journal` and the `TreeMap` / `Allocation` imports of the two report classes
   are now unused (harmless).
7. **Packaging changes** (add / edit / archive) do not change the product's version: the grid save then still works
   with the version it read; only the grid and the product form are versioned, as asked.
8. The import performance numbers are from one run on this PC; the update path (23 s) spends most of its time in the
   checks (loading existing products / barcodes), not in the writes.
9. Arabic texts (≈ 110 new keys, the permission description, « استرداد ») are mine: covered by the native-speaker review.
10. `reports/` is in `.gitignore`: this report is not in git (as before). My edit scripts left some Java files with
    CRLF in the working copy (Git stores LF).

## Files changed, in simple words

**Backend — migrations**
- `V20__ledger_reversal_integrity.sql`: the two ledger triggers now also check the kind and source of a reversal and
  the two legs of a transfer.
- `V21__document_tax_breakdown.sql`: the two TVA-per-rate tables, and their back-fill with the calculator's rule.
- `V22__optimistic_locking_and_hardening.sql`: version columns; order closing columns; refund allocation column;
  user_access audit columns; platform.settings.view grant; an audit index.

**Backend — Java**
- `shared/persistence/Versions`, `CompanyScopedRepository` (lock by id), `shared/web/Errors.staleVersion`, `SqlArrays.text`:
  the shared pieces of optimistic locking and of the batch import.
- `platform/AuditTrail` (public), `platform/audit/AuditJournal` + `AuditController`: write and read the audit journal.
- `sales/document/SalesTaxes`, `purchases/document/PurchaseTaxes`: the stored TVA rows; the validation services store
  them and write audit rows; the read services and `SalesReports` / `PurchaseReports` read them.
- `SalesDocument`, `PurchaseDocument`, `StockTransfer`, `InventoryCount`, `Payment`, `Product`, `Partner`, `Company` + their
  DTOs / services / controllers: the version (and the PUT check); `PurchaseValidationService.close`, `PurchaseRules`:
  order closing.
- `payments/payment/RefundTargets` (new), `PaymentAllocator` (rewritten), `PaymentAllocations`, `PaymentDrafts`,
  `PaymentActions`, `PaymentReads`, `PaymentController`, `Statements`, `Aging`, `CustomerPaymentTotals`,
  `sales/CustomerPaymentParts`, `SalesExposure`, `SalesReceivables` / `PurchasePayables` (credit notes): refunds.
- `ProductService`, `PriceGridService`, `CustomerService`, `CompanySettingsService`, `ImportService`, `PaymentInstruments`,
  `CashSessions`, `StockTransferService`, `InventoryCountService`: audit rows.
- `ProductImporter`: batch writes. `Permission`, `SystemRole`, `SettingsAccess`, settings / stamp-duty controllers:
  settings.view. `UserRepository`: user_access authors. `PaymentReports.cashBoxes` + `ReportController`: the cash journal
  list. `PrintLabels`: « Remboursement ».
- Tests: 5 new classes (`LedgerReversalIntegrityTests`, `TaxBreakdownMigrationTests`, `RefundIntegrationTests`,
  `HardeningSweepIntegrationTests`, `ImportPerformanceTests`), `IntegrationTestBase.putCurrent`, and the existing tests
  adapted (versioned PUTs, the Gérant now reads settings).

**Frontend**
- `api/staleVersion.ts` (new), `documents/useDocumentEditor.ts`, `crud/EntityDrawer.tsx`, `payments/PaymentEditorPage.tsx`,
  `masterdata/PricesTab.tsx` / `ProductsPage` / `PartnersPage` / `api.ts` / `types.ts`, `settings/CompanyPage` +
  `companyRequest`, the detail types: send the version, ask « recharger ? ».
- `settings/AuditPage.tsx` + `auditApi.ts` (new), `router.tsx`, `layout/menu.ts`: the audit screen and the settings.view
  routes / menu; `CompanyPage` read-only.
- `payments/` (`api`, `types`, `allocation`, `AllocationTable`, `paymentLogic`, `PaymentListPage`, `PaymentEditorPage`):
  refunds.
- `purchases/` (`PurchaseEditorPage`, `ReceptionStatusTag`, `api`, `types`): « Solder la commande », « Soldée ».
- `reports/CashJournalPage` + `api`: the cash boxes from the new endpoint.
- `i18n/fr.json`, `ar.json`: the new texts. `README.md`: a real README.
- Tests: `settings/hardening.test.tsx` (new), new cases in `purchases.test.tsx` and `payments.test.tsx`, fixtures with
  `version`.

**Docs**: BLUEPRINT (rules, ticks, v1.1 backlog, accountant checklist).

## In simple words: why each change matters before the first client
- **Versions**: two people editing the same invoice draft used to overwrite each other silently; now the second one is
  told and reloads.
- **Stored TVA**: the TVA per rate was recalculated each time a PDF or a journal was made; it is now written once, at
  validation, from the same calculation as the totals, so a later code change can never change an old invoice's TVA.
- **Audit**: when a price, a credit limit or a cash difference is questioned, the journal says who, when, before → after.
- **Refunds**: money given back to a customer (or received back from a supplier) now has its own document, and the
  statement, the aging and the credit limit all agree.
- **Import**: a client's 20 000-product catalogue loads in seconds instead of two and a half minutes.

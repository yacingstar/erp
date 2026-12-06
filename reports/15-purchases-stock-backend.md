# 15 — Purchases and stock backend: receptions, CMUP, transfers, inventory, numbering

Status: **all checks green → committed on `feature/purchases-stock-backend`, merged `--no-ff` into `main`, branch deleted.**
(Commit `aa1796b` "Add purchases and stock: receptions, CMUP, transfers, inventory, numbering", merge `438e0df`.)

## Results in one table

| Check | Result |
|---|---|
| `.\mvnw -q compile` | exit 0 |
| `.\mvnw test` | **Tests run: 131, Failures: 0, Errors: 0 — BUILD SUCCESS** (80 before + 51 new), 6 min 03 s |
| App start on the dev database | `Successfully validated 12 migrations`, `Schema "public" is up to date`, `Started BackendApplication in 70.6 s`; stopped afterwards (port 8080 free) |
| curl on the running app (demo account) | login 200; `/api/stock/levels`, `/api/purchases/documents`, `/api/stock/transfers`, `/api/stock/counts` → empty pages 200; `/api/stock/valuation` → `totalValue: 0.00`; not-invoiced → `[]`; unknown document → 404 `NOT_FOUND`; company settings show `allowNegativeStock: false` |

**No migration added** (V1–V12 already had every table, constraint, trigger and grant needed). **No dependency added.**
(The ArchUnit classes used in one new test come with `spring-modulith-starter-test`, already in the pom.)

One bug found by my own tests and fixed before the commit: a SQL text block in `ProductCatalog.stockKeys` lost its
leading space (Java strips text-block indentation), giving `:companyAND`. Tests caught it; fixed.

## PART 1 — shared building blocks

### a) Totals calculator — `shared.totals.DocumentTotals` (+ `Allocation`)
Pure Java, BigDecimal, no Spring. Input: lines (qty, unit price HT, discount %, TVA rate) + global % + 3 flags
(customer exempt, customer IFU, company IFU) + stamp duty rule (`none`, `fixed(amount)` for purchases,
`fromBrackets(list)` for sales). Output: line totals, TVA per rate (base + TVA), subtotal, global discount, total HT,
total TVA, stamp duty, TTC. Exactly the BLUEPRINT Group 3 rules; where the rule is silent I chose (and wrote in BLUEPRINT
Group 3, "to be confirmed by the accountant"):
- the "HT base of a rate after global discount" = its line totals minus its share of the global discount, shares
  in proportion, **to the cent with the largest-remainder method** (`Allocation`) so the bases always add up to total HT;
- rounding HALF_UP to 2 decimals only at the 3 points of the rule;
- stamp duty from brackets: base = HT + TVA, bracket `from <= base < to`, duty = max(round(base × rate), minimum),
  0 if no bracket or base 0. (Whole amount × the bracket rate, not "per slice" — please confirm.)

`Allocation.spread` is reused for landed costs.

### b) Numbering — `platform.DocumentNumbering` + `platform.DocumentType` (public API)
- `DocumentType`: the 12 codes of report 11 with their prefix code (`PURCHASE_RECEIPT` → `BR`). The onboarding CLI
  now uses this enum (same 12 rows as before).
- `nextNumber(type, depotId, date)`: `@Transactional(MANDATORY)` (fails outside a transaction), `SELECT … FOR UPDATE`
  on the series row, `UPDATE next_number + 1`, returns `prefix + zero-padded number`.
- Per-depot series if that depot has a row for this type (any year), else the company series.
- New year: row created on demand (`INSERT … ON CONFLICT DO NOTHING`, so two creators can't clash); its prefix comes
  from the previous year's row with the year replaced (`FAC/2026/` → `FAC/2027/`), else the CLI pattern `FA-2027-`;
  same padding.
- Pending-hardening item ticked.

## PART 2 — stock module

### Public API (package `dz.erp.backend.stock`)
| Class | What |
|---|---|
| `StockLedger.record(moves)` | the ONLY writer of `stock_move`: sorts by product_id, lot_id (then depot, line), checks lots, CMUP update, clean `INSUFFICIENT_STOCK` |
| `StockLedger.reverse(source, lineIds)` | exact reversal rows (same depot/product/lot, **same move type, source line and unit cost**, opposite quantity), same sort, reverse CMUP effect |
| `StockLedger.quantity / companyStock` | current stock queries |
| `StockLots.resolve / requireLotOfProduct / lots` | find-or-create lots (number + expiry), lot rules |
| `MoveType`, `MoveSource`, `StockMoveRequest`, `RecordedMove` | the move vocabulary |
| `StockMoveSourceResolver` (interface) | lets purchases tell the stock card "this line is BR-2026-00012" **without** stock depending on purchases (that would be a cycle) |

`INSUFFICIENT_STOCK` from the trigger → **409** `{"code":"INSUFFICIENT_STOCK","details":{productId, productCode,
depotId, depotCode, lotId, lotNumber, requestedQuantity, resultingQuantity, availableQuantity}}`. Names are loaded
*before* the inserts, because after a database error PostgreSQL refuses every further query in that transaction.

Lot rules: `track_lots` **or** `track_expiry` → lot required (`LOT_REQUIRED`; a lot carries the expiry, so expiry
tracking needs one); `track_expiry` → expiry required (`EXPIRY_REQUIRED`); untracked product with a lot →
`LOT_NOT_TRACKED`; same number = same lot; other expiry → `LOT_EXPIRY_MISMATCH` (409).

### product.cost_price and the module boundary
The column is in the master-data table, the value belongs to stock. Master data exposes **one** public setter:
`masterdata.ProductCostPrices.set(productId, cmup)` (+ `lockAndGet` = `SELECT cost_price … FOR UPDATE`). Only stock calls
it — checked by a new ArchUnit test in `ModularityTests` (no class outside `stock` / `masterdata` may use it).
Purchases never touch the CMUP: they hand moves with a unit cost to `StockLedger`, which computes it.

### Endpoints
| Method | Path | Permission |
|---|---|---|
| GET | `/api/stock/levels?depotId=&familyId=&belowMin=&q=&page=&size=` | stock.view |
| GET | `/api/stock/products/{productId}/card?depotId=&from=&to=&page=&size=` | stock.view (`unitCost` only with masterdata.cost.view) |
| GET | `/api/stock/valuation?depotId=&page=&size=` | stock.view **and** masterdata.cost.view |
| GET | `/api/stock/fefo?productId=&depotId=&quantity=` | stock.view |
| GET | `/api/stock/transfers?status=&depotId=&from=&to=&q=&page=&size=&sort=` · `/{id}` | stock.view |
| POST · PUT `/{id}` · DELETE `/{id}` | `/api/stock/transfers` (drafts) | stock.transfer |
| POST | `/api/stock/transfers/{id}/validate` · `/{id}/cancel {reason}` | stock.transfer |
| GET | `/api/stock/counts?kind=&status=&depotId=&q=&page=&size=&sort=` · `/{id}` | stock.view (`unitCost` with cost.view) |
| POST · PUT `/{id}` · DELETE `/{id}` | `/api/stock/counts` (drafts) | stock.count (INITIAL: + masterdata.cost.view) |
| POST | `/api/stock/counts/{id}/validate` | stock.count |
| GET / PUT | `/api/settings/company` — new field `allowNegativeStock` | platform.settings.edit |

- Levels: depot + product rows (sum of lots) with the lots (non-zero, earliest expiry first), `belowMin` = depot
  quantity < product.min_stock, sorted by product code. Product filter/order come from master data and are joined with
  `unnest(:ids, :mins) WITH ORDINALITY` (new helper `shared.persistence.SqlArrays`).
- Stock card: oldest first, running balance per depot (it includes moves before `from`), opening/closing balances,
  source document type + number.
- Valuation: quantity × CMUP rounded to 2 per product, `totalValue` of all products.
- FEFO: earliest expiry first, lots without expiry last, split over lots; **expired lots are never suggested**
  (`expiredQuantity` reported); `covered` / `shortfall`.
- Transfers: validate = number `STOCK_TRANSFER` (series of the source depot) + per line `TRANSFER_OUT` at A and
  `TRANSFER_IN` at B, both at the current CMUP (CMUP unchanged); cancel = reversal (reason required).
- Counts: INITIAL = counted qty + unit cost (required), validation → `INITIAL_IN` at those costs (CMUP by the formula:
  no stock before → CMUP = typed cost). COUNT = validation locks the products, freezes `expected_qty` from
  stock_level, creates `ADJUSTMENT_IN/OUT` for the differences at the current CMUP. No cancel. One line per product +
  lot (`DUPLICATE_LINE`).
- Common document errors (added to `shared.web.Errors`): `NOT_DRAFT`, `NOT_VALIDATED`, `EMPTY_DOCUMENT` (409).
- Validate / cancel lock the document row first (`findForUpdate…`), so two clicks can't validate a draft twice.

## PART 3 — purchases module (package `purchases.document`)

| Method | Path | Permission |
|---|---|---|
| GET | `/api/purchases/documents?docType=&status=&supplierId=&from=&to=&q=&page=&size=&sort=` | purchases.view |
| GET | `/api/purchases/documents/{id}` | purchases.view (`unitCost` with cost.view) |
| POST | `/api/purchases/documents` → 201 | purchases.create (CREDIT_NOTE: purchases.credit_note) |
| PUT · DELETE | `/api/purchases/documents/{id}` (drafts only) | same |
| POST | `/api/purchases/documents/{id}/validate` | purchases.validate (CREDIT_NOTE: purchases.credit_note) |
| POST | `/api/purchases/documents/{id}/cancel {reason}` | purchases.cancel (ORDER, RECEIPT only) |
| GET | `/api/purchases/documents/{id}/landed-costs` | purchases.view |
| POST · PUT `/{costId}` · DELETE `/{costId}` | `/api/purchases/documents/{id}/landed-costs` (draft RECEIPT / direct INVOICE) | purchases.create |
| GET | `/api/purchases/receipts/not-invoiced?supplierId=` | purchases.view |

`q` searches our number and the supplier's invoice number; sort `docDate` (default, newest first), `number`,
`totalTtc`, `createdAt`. The `@PreAuthorize` lets both create/credit_note in; the service then checks the exact one for
the document type (403 `FORBIDDEN`).

Rules implemented (BLUEPRINT Group 4):
- **Drafts**: lines with product, packaging, lot (+ expiry) on documents that move stock, quantity → `qty_base`
  (× packaging, 3 decimals), unit price HT, discount %, TVA rate snapshot from the product; global discount; supplier
  snapshot + `company_tax_regime` refreshed at each save (the columns are NOT NULL) and **taken again at validation**;
  totals by the shared calculator.
- **ORDER**: validate (`BC-…`), cancel (refused with `ORDER_HAS_RECEIPTS` once a reception is validated); per line
  `receivedQtyBase` / `remainingQtyBase`; `receptionStatus` NOT_RECEIVED / PARTIALLY_RECEIVED / FULLY_RECEIVED
  (computed, in the list and the detail).
- **RECEIPT**: free, or from one validated order of the same supplier (`sourceDocumentId` + `sourceLineId`; product
  / packaging / price / discount come from the order line); `QUANTITY_EXCEEDS_REMAINING` at save AND at validation
  (under the order's row lock, so two drafts can't both take the same remaining). Landed costs VALUE / QUANTITY.
  Validate = number + unit cost per line + `PURCHASE_IN` + CMUP. Cancel = `RECEIPT_INVOICED` if on any invoice (even a
  draft), else reversal (`INSUFFICIENT_STOCK` if already gone), reason required.
- **INVOICE**: `receiptIds` → lines copied, `movesStock false`, links in `purchase_invoice_receipt`, a reception is on
  one invoice only (`RECEIPT_ALREADY_INVOICED`); otherwise direct (`movesStock true`: like a reception, landed costs).
  Supplier invoice number + date required at validation, unique per supplier + type (`DUPLICATE_SUPPLIER_INVOICE`,
  also checked at save because the unique index applies to drafts too); stamp duty typed; never cancellable
  (`NOT_CANCELLABLE`).
- **CREDIT_NOTE**: must reference a validated invoice of the supplier; `returnsGoods: true` → lines = invoice lines,
  `PURCHASE_RETURN_OUT` at the current CMUP (kept in the line's `unit_cost`), quantity ≤ invoiced − earlier returns
  (`RETURN_EXCEEDS_INVOICED`); `false` → price correction, no stock. Return-cost rule written in BLUEPRINT Group 4 as
  "to be confirmed by the accountant".
- Other codes: `SOURCE_NOT_VALIDATED`, `LANDED_COSTS_NOT_ALLOWED` (409), `INVALID_REFERENCE`, `VALIDATION_ERROR` (400).
  Race fallbacks added in `ApiExceptionHandler`: constraint `…supplier_invoice…` → `DUPLICATE_SUPPLIER_INVOICE`,
  `purchase_invoice_receipt_receipt_uq` → `RECEIPT_ALREADY_INVOICED`.

## The CMUP rules, with one worked example

```
IN move:          new CMUP = (stock before x CMUP + qty x unit cost) / (stock before + qty);  stock before <= 0 → unit cost
stock before:     the product in ALL depots of the company, read under the product row lock
OUT, transfers, adjustments: carry the current CMUP, never change it
cancelled IN:     new CMUP = (stock x CMUP - qty x cost) / (stock - qty) if stock - qty > 0, else keep the CMUP
                  (also kept if the result would be negative — my addition: cost_price can't be < 0)
unit cost:        NORMAL (line HT + landed) / qty_base ;  IFU (line HT + line TVA + landed) / qty_base
```

Example (tested in `PurchaseCmupIntegrationTests`):
1. Reception 1: 10 pieces at 100.00 HT. Stock before 0 → CMUP = **100.0000**.
2. Reception 2: 10 pieces at 200.00. (10 × 100 + 10 × 200) / 20 = 3000 / 20 = **150.0000**, stock 20.
3. Reception 2 is cancelled: (20 × 150 − 10 × 200) / (20 − 10) = (3000 − 2000) / 10 = **100.0000**, stock 10.

With landed costs by value (A 10 × 100 = 1000, B 30 × 50 = 1500, transport 200): A gets 200 × 1000/2500 = 80,
B 120 → unit costs (1000 + 80) / 10 = **108**, (1500 + 120) / 30 = **54**. By quantity: A 50, B 150 → **105** / **55**.
IFU company, 10 × 100 at 19 %: (1000 + 190) / 10 = **119**.

## How the modules talk

```
purchases ──► stock ──► masterdata (ProductCatalog, ProductCostPrices)
    │           └─────► platform  (DocumentNumbering, CompanyDirectory)
    ├─────────────────► masterdata (ProductCatalog, SupplierDirectory)
    └─────────────────► platform  (DocumentNumbering, CompanyDirectory)
purchases implements stock.StockMoveSourceResolver (a bean stock collects) → no stock → purchases arrow
```
Every cross-module call goes to a public class in the other module's base package; nobody reads another module's
tables. `ModularityTests` (Spring Modulith verify, no cycle) is green.

## PART 5 — tests (51 new; Testcontainers postgres:18, app as `erp_app`, real CLI tenants)

| Class | Tests | Proves |
|---|---|---|
| `DocumentTotalsTests` (nested) | 19 | line rounding HALF_UP (2.345 → 2.35, 99.9999 → 100.00, discount), per-rate vs per-line TVA, several rates, exact and remainder-cent global discount spread, bases = total HT, exempt / IFU customer / IFU company, stamp brackets boundaries (299.9999, `from` included, 1499.99985, open bracket) and minimum, no bracket, stamp on HT + TVA, fixed stamp, bad inputs |
| `AllocationTests` | 4 | exact shares, missing cents to largest remainders, never negative, bad inputs |
| `CmupTests` | 4 | the formulas by hand, cancel cases (nothing left, negative), lock order of moves |
| `NumberingIntegrationTests` | 6 | format/prefix helpers, **rolled-back validation gives its number back**, MANDATORY transaction, **2 threads: second waits for the lock, 00001 + 00002**, new year from a custom prefix + default prefix, per-depot series and its next year |
| `PurchaseCmupIntegrationTests` | 8 | two receptions (115), IFU includes TVA (119, 36.33), landed by value and quantity, cancel restores CMUP (100) with exact reversal row, cancel refused after an ADJUSTMENT_OUT (409 details, nothing changed), return at CMUP 150 (CMUP unchanged, stock 16) + `RETURN_EXCEEDS_INVOICED`, **concurrency**: ledger-level (second waits > 500 ms, final 115) and API-level parallel reception + direct invoice (final 115) |
| `PurchaseFlowIntegrationTests` | 3 | order with a carton packaging → partial receptions → remaining → `QUANTITY_EXCEEDS_REMAINING` (at save, and the second of two competing drafts at validation) → FULLY_RECEIVED → not-invoiced list → invoice grouping 2 receptions (4 lines, 2825.00) → `RECEIPT_ALREADY_INVOICED` → `RECEIPT_INVOICED`, `ORDER_HAS_RECEIPTS`, `NOT_CANCELLABLE`; direct invoice moves stock (620.00 with stamp 25), `DUPLICATE_SUPPLIER_INVOICE` (other supplier OK); shared calculator on a draft (1741.50), PUT whole draft, snapshot, validation errors |
| `StockIntegrationTests` | 4 | lots required / expiry / not tracked / mismatch, FEFO order + split + expired skipped + shortfall, transfer (both legs at CMUP, number not burnt by the failed validation, stock card balances + document numbers, cancel), INITIAL sets stock + CMUP, COUNT adjustments (-3 / +2 at CMUP, DB `difference` agrees), valuation (660.83), levels filters + belowMin + paging, **allowNegativeStock** off → refused, on → -2 |
| `PurchaseStockAccessIntegrationTests` | 2 | Magasinier creates but can't validate / cancel / credit note / INITIAL count; no `unitCost` / CMUP anywhere for him, valuation 403; Gérant validates and sees costs; Commercial no purchases; **company isolation**: 9 calls on company-2 documents / counts / product card → 404 `NOT_FOUND`, empty lists, company-2 references → `INVALID_REFERENCE`, company 2 still sees its own |
| `EndpointPermissionTests` (changed) | 1 | now also `/api/stock` and `/api/purchases`, every code of an `and`/`or` expression must exist (> 80 endpoints) |
| `ModularityTests` (+1) | 3 | only stock (and master data itself) uses `ProductCostPrices` |

Note: surefire prints "Tests run: 0" for `DocumentTotalsTests` itself; its 19 tests are counted under the nested classes.

## Things noticed but NOT fixed

1. **Global discount on a purchase is not in the unit cost.** The BLUEPRINT rule says "line total HT" (before the
   global discount), and I followed it literally. With a 5 % global discount the CMUP is 5 % too high. Question for
   the accountant; if the discount must lower the cost, it is one place: `PurchaseCalculations.unitCost`.
2. **Depot access per user is not checked** on documents (`CurrentUser.depotIds`): a user limited to depot A can make
   a transfer from depot B. Not asked; worth adding for all document modules at once.
3. Stock levels list only depot + product pairs that had at least one move: a product with a minimum stock that was
   never received doesn't appear under `belowMin`.
4. `move_date` = the validation moment (database `now()`), not the document date; the stock card is ordered by move id.
5. COUNT validation locks the products against receptions, but a sale / transfer of the same product between "read
   expected" and "write adjustment" could still make the final level differ from the counted one (rare).
6. Reversing an OUT move (future: cancelled delivery note) leaves the CMUP unchanged; the sales step should confirm.
7. An order partly received can't be "closed" for its remaining quantity (cancel is refused once received).
8. An invoice from receptions copies their lines and they can't be edited: if the supplier bills another price than
   the reception, the CMUP is not corrected (needs a cost-adjustment feature later).
9. Changing the CMUP doesn't write `updated_at/by` nor an `audit_log` row (the audit item is still pending).
10. **Frontend**: `allowNegativeStock` follows the "PUT = whole object" rule (left out = false). The current settings
    screen doesn't send it, so saving company info there resets it to false. The frontend must add the field.
11. Lots typed on a draft are created at save; a deleted draft leaves its (harmless, empty) lots.
12. Performance not measured: the levels query passes all matching product ids as an array, valuation is computed in
    memory. Fine for thousands of products; measure with 20 000.
13. Due date is not computed from the supplier's payment terms.
14. The first Testcontainers context start took ~3.5 min on this machine (Docker); the whole suite took 6 min.
15. `reports/` is in `.gitignore`, so this report is not in git (as before).

## In simple words

**How a reception becomes stock and cost.** The warehouse keeper types a draft: supplier, depot, lines (product,
carton or piece, lot, quantity, price). Each save converts the quantity into pieces (`qty_base`) and recomputes the
totals. When the Gérant clicks *Valider*:
1. the system gives the next number (BR-2026-00042) from the numbering table;
2. it copies the supplier's name, NIF… and our tax regime onto the document (so later edits of the supplier don't
   change it);
3. it spreads the transport costs over the lines and computes each line's real cost per piece (NORMAL: price HT +
   transport; IFU: + TVA, because an IFU company can't recover it);
4. it hands the lines to the stock module: "10 pieces of P1 enter depot PRIN at 108.00". The stock module locks the
   product, reads how many pieces the company already has in all depots and at which average cost, writes the move
   (the database trigger adds the pieces to the depot's stock), and stores the new average cost (CMUP) on the product.

**Why validation is one transaction.** These four steps change five tables. If the stock step fails (a lot is missing,
the stock would go negative…) and the number had already been saved, there would be a hole in the legal numbering;
if the moves were saved but not the document status, the goods would be counted twice. So everything runs in ONE
database transaction: PostgreSQL keeps all the changes "pending" and makes them visible together at COMMIT — or, at the
first error, throws them all away, number included (the next document gets that number: no gap). The locks taken on
the way (the numbering row, the product row, the source order) make two users who click at the same moment wait for
each other instead of both reading the same old value.

## Files changed, in simple words

**Shared kernel**
- `shared/totals/DocumentTotals.java`: the totals calculator (BLUEPRINT rules), used by purchases, later by sales.
- `shared/totals/Allocation.java`: splits an amount to the cent (global discount, landed costs).
- `shared/persistence/SqlArrays.java`: pass a Java list as one PostgreSQL array.
- `shared/web/Errors.java`: `NOT_DRAFT`, `NOT_VALIDATED`, `EMPTY_DOCUMENT`.
- `shared/web/ApiExceptionHandler.java`: two more race codes from constraint names.

**Platform**
- `DocumentType.java`, `DocumentNumbering.java`: the numbering API.
- `CompanyDirectory.java`: tax regime and depots of the current company, for other modules.
- `onboarding/TenantOnboarding.java`: uses `DocumentType`.
- `settings/Company.java`, `CompanySettingsDto.java`: `allowNegativeStock`.

**Master data** (new public door for other modules)
- `ProductCatalog.java` (products, packagings, keys for stock lists), `SupplierDirectory.java` (supplier snapshot),
  `ProductCostPrices.java` (lock + the ONE CMUP setter).

**Stock**
- `MoveType`, `MoveSource`, `StockMoveRequest`, `RecordedMove`: the words of the ledger.
- `StockLedger.java`: writes moves, CMUP, reversals, clean INSUFFICIENT_STOCK. `Cmup.java`: the formulas.
- `StockLots.java`: lots and their rules. `StockMoveSourceResolver.java`: "which document is this line?".
- `common/StockAccess.java`: permissions. `query/*`: levels, stock card, valuation, FEFO.
- `transfer/*`: transfers (entity, repositories, service, controller, resolver). `count/*`: inventory counts (same).

**Purchases** (`purchases/document/*`)
- entities and repositories of the 4 tables; `PurchaseDto` (JSON); `PurchaseAccess` (permissions);
  `PurchaseCalculations` (totals, landed costs, unit cost); `PurchaseQuantities` (received / returned / status);
  `PurchaseRules` (remaining quantities, duplicate bill); `PurchaseDraftService`, `PurchaseValidationService`,
  `PurchaseReadService`, `PurchaseController`; `PurchaseMoveSources` (stock card names).

**Docs**: `BLUEPRINT.md` — calculator precisions (Group 3), unit cost / landed costs / return-cost rule (Group 4),
CMUP on cancel + lot rules (Group 5), two pending items ticked, optimistic-locking item added.

**Tests**: `DocumentTestBase` (new helpers), `ApiClient` / `IntegrationTestBase` (DELETE), the new classes above,
`EndpointPermissionTests` and `ModularityTests` extended.

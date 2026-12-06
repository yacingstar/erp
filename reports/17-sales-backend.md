# 17 — Sales backend: proforma, delivery, invoice, credit note, counter sale, credit and price controls (V13)

Status: **all checks green → committed on `feature/sales-backend`, merged `--no-ff` into `main`, branch deleted.**
(Commit `a538257` "Add sales: proforma, delivery, invoice, credit note, counter sale, credit and price controls (V13)", merge `5a15acd`.)

## Results in one table

| Check | Result |
|---|---|
| `.\mvnw -q compile` | exit 0 |
| `.\mvnw test` | **Tests run: 176, Failures: 0, Errors: 0 — BUILD SUCCESS** (163 before + 13 new), 16 min 43 s (the machine was also running the frontend tests at the same time) |
| `npm run lint` (oxlint) | exit 0, no warning |
| `npm test` (vitest) | **21 files, 187 tests passed** (184 before + 3 new). A first run made while the backend suite was running timed out in 13 tests (machine overloaded); run again alone: all green |
| `npm run build` | OK, no big-bundle warning (largest chunk 435 kB, unchanged) |
| App start on the dev database | `Successfully validated 13 migrations`, `Migrating schema "public" to version "13 - sales rules"`, `Started BackendApplication in 43.5 s`. On the dev database after V13: Propriétaire OWNER + credit_override, Gérant MANAGER + credit_override, Caissier CASHIER, Magasinier STOREKEEPER, Commercial SALES (no credit_override), `max_discount_pct` 0.00; `GET /api/sales/documents` without login → 401. App stopped afterwards (port 8080 free). No demo data created |

**One migration added: `V13__sales_rules.sql`. No dependency added** (backend and frontend). The migration test uses
`org.flywaydb.core.Flyway` directly; Flyway is already a dependency (`spring-boot-starter-flyway`).

## PART 1 — small items from report 16

| Item | What I did | Where |
|---|---|---|
| a) Arabic "Avoir" | Every Arabic text with أفوار / أفاتير replaced: credit note = **إشعار دائن**, supplier credit note = **إشعار دائن للمورد**, plural **الإشعارات الدائنة (للموردين)**. 11 keys: `errors.NOT_CANCELLABLE`, `menu.purchaseCreditNotes`, `purchases.titles/short/new/one.CREDIT_NOTE`, `purchases.creditKind.financial/chooseTitle`, `purchases.fields.supplierCreditNumber/creditKind`, `purchases.createCreditNote`. A new test fails if أفوار ever comes back. | `frontend/src/i18n/ar.json` |
| b) Last purchase price | `GET /api/purchases/last-price?productId=&packagingId=&supplierId=` (purchases.view): unit price HT of the latest line (date, then validation time, then line) of a **validated** reception or supplier invoice, same packaging; the asked supplier's documents first, else any supplier (`sameSupplier: false`); `found: false` when never bought. The purchase editor asks for it when a NEW line is added by the scan field (a +1 on the same line keeps its price). `ScanField` now waits for an async `onProduct`, so scanned lines stay in scan order. | `PurchaseLastPrices.java`, `PurchaseController`, `purchases/api.ts`, `purchaseDocument.ts`, `PurchaseEditorPage.tsx`, `documents/ScanField.tsx` |
| c) Lots of a product in a depot | `GET /api/stock/products/{productId}/lots?depotId=` (stock.view): lots with quantity > 0, FEFO order (earliest expiry first, no expiry last), `expired` flag. New public stock API `stock.StockAvailability` (`lotsInStock`, `fefo`, `plan`), also used by `/api/stock/fefo` and by the sales FEFO. The transfer editor uses the endpoint (one call per tracked product instead of searching the levels list); an expired lot stays choosable but is marked "périmé". | `StockAvailability.java`, `StockQueries`, `StockQueryController`, `stock/api.ts`, `TransferEditorPage.tsx` |
| d) BLUEPRINT | Pending: "Minimum stock per depot (today per product)", "Refresh a user's depot list and permissions without a new login (user management)", "Counter sale records its payment and cash movement in the open cash session (phase F)". Group 5: new row **Depot access** (stock views show all depots on purpose; documents are restricted to the user's depots). Also: `role.system_code` (Group 1), a "Sales rules" table (Group 3), one accountant question (customer return at the original cost). | `BLUEPRINT.md` |

## PART 2 — migration V13__sales_rules.sql

1. `role.system_code TEXT` (CHECK `OWNER, MANAGER, CASHIER, STOREKEEPER, SALES`, only on `is_system` roles, unique per
   tenant when not null). Back-filled from the names the CLI gave (`Propriétaire` → OWNER, `Gérant` → MANAGER,
   `Caissier` → CASHIER, `Magasinier` → STOREKEEPER, `Commercial` → SALES). `SystemRole` got `systemCode()` and the
   onboarding CLI writes it.
2. `sales.credit_override` ("Valider une vente qui dépasse le plafond de crédit du client"): `Permission.SALES_CREDIT_OVERRIDE`;
   OWNER has all, MANAGER = all except users/settings, so the CLI defaults include it automatically; the migration
   inserts it for the OWNER / MANAGER system roles of every existing tenant (`ON CONFLICT DO NOTHING`).
3. `company.max_discount_pct NUMERIC(5,2) NOT NULL DEFAULT 0` (CHECK 0..100), in `GET/PUT /api/settings/company`
   (`maxDiscountPct`; PUT = whole object: left out = 0).

RLS detail: `role` and `role_permission` have FORCE ROW LEVEL SECURITY. A backfill without a tenant would update **no
row** with a non-superuser owner (production). The migration turns FORCE off for these two tables, backfills, and turns
it on again — all inside the one Flyway transaction (nobody sees the tables without FORCE). The test checks FORCE is
back.

## PART 3 — the sales module

### Endpoints

| Method | Path | Permission |
|---|---|---|
| GET | `/api/sales/documents?docType=&status=&customerId=&depotId=&from=&to=&q=&counterSale=&page=&size=&sort=` | sales.view |
| GET | `/api/sales/documents/{id}` | sales.view (`unitCost` only with masterdata.cost.view) |
| POST | `/api/sales/documents` → 201 | sales.create (CREDIT_NOTE: sales.credit_note) |
| PUT · DELETE | `/api/sales/documents/{id}` (drafts) | same |
| POST | `/api/sales/documents/{id}/validate` body optional `{acceptBelowCost}` | sales.validate (CREDIT_NOTE: sales.credit_note) |
| POST | `/api/sales/documents/{id}/cancel {reason}` | sales.cancel (PROFORMA, DELIVERY) |
| POST | `/api/sales/documents/{id}/convert {targetType: DELIVERY\|INVOICE, depotId?, docDate?}` → 201 | sales.create |
| GET | `/api/sales/documents/{id}/margin` | sales.view **and** masterdata.cost.view |
| GET | `/api/sales/deliveries/not-invoiced?customerId=` | sales.view |
| POST | `/api/sales/counter` → 201 | sales.counter |
| GET | `/api/purchases/last-price?productId=&packagingId=&supplierId=` | purchases.view |
| GET | `/api/stock/products/{productId}/lots?depotId=` | stock.view |

`q` = our number or the customer name. Sort: `docDate` (default, newest first), `number`, `totalTtc`, `createdAt`,
`customerName`. Inside requests: `sales.price_override`, `sales.credit_override`, `masterdata.cost.view`.

New error codes: `PRICE_CHANGE_NOT_ALLOWED` (403, `levelPrice`, `unitPriceHt`, `field`), `DISCOUNT_EXCEEDS_MAX` (403,
`maxDiscountPct`, `field`), `PRICE_NOT_DEFINED` (409), `BELOW_COST_CONFIRMATION_REQUIRED` (409, `lines[]`),
`BELOW_COST_NOT_ALLOWED` (409, `products[]`), `CREDIT_LIMIT_EXCEEDED` (409), `DELIVERY_ALREADY_INVOICED`,
`DELIVERY_INVOICED`, `DELIVERIES_DIFFERENT_DISCOUNTS`, `NOT_A_PROFORMA` (409). Reused: `NOT_DRAFT`, `NOT_VALIDATED`,
`EMPTY_DOCUMENT`, `NOT_CANCELLABLE`, `SOURCE_NOT_VALIDATED`, `RETURN_EXCEEDS_INVOICED`, `INSUFFICIENT_STOCK`,
`DEPOT_NOT_ACCESSIBLE`, `INVALID_REFERENCE`, `VALIDATION_ERROR`, `FORBIDDEN`, `NOT_FOUND`. The frontend has no text for
the new codes yet (sales screens = prompt 19).

### Documents

- **Drafts** (all types): customer (active), depot (active + user access), lines with product, packaging, optional lot,
  quantity → `qty_base`, unit price HT (empty = price level / source line), discount %, TVA snapshot; global discount;
  customer snapshot + price level refreshed at every save and **taken again at validation**; due date = doc date +
  customer `payment_terms_days` when empty; totals by the shared `DocumentTotals` (customer TVA-exempt / IFU, company IFU;
  stamp duty for an INVOICE paid CASH).
- **PROFORMA**: validate (`PF-…`), cancel, **convert** → a DELIVERY or direct INVOICE draft (lines copied with
  `sourceLineId`, `sourceDocumentId` = the proforma). Never moves stock. Its detail lists the documents made from it.
- **DELIVERY**: validate = number + snapshot + FEFO lots + `SALE_OUT` via `StockLedger` (`unit_cost` = CMUP of that
  moment, from the recorded move); cancel = `DELIVERY_INVOICED` if on any invoice (even a draft), else reversal moves
  (reason required; CMUP unchanged).
- **INVOICE**: `deliveryIds` → lines copied (lot + cost kept), `movesStock false`, links in `sales_invoice_delivery`
  (a BL on one invoice only: `DELIVERY_ALREADY_INVOICED`); or direct (`movesStock true`, like a BL). `paymentMethod`
  required at validation; stamp duty only for CASH; `stampDutyNoBracket: true` when no bracket applies; never
  cancellable.
- **CREDIT_NOTE**: from a validated invoice of the customer; `returnsGoods: true` → lines = invoice lines,
  `SALE_RETURN_IN` at the original line's `unit_cost`, quantity <= invoiced − already returned
  (`RETURN_EXCEEDS_INVOICED`, at save and at validation under the invoice lock); otherwise financial (free lines, no
  stock). Global discount defaults to the invoice's. Totals are stored positive and lower the balance.
- **Counter sale**: `POST /api/sales/counter` = draft + validation in ONE transaction, `is_counter_sale`, COMPTOIR
  (or `customerId`), depot with access check, CASH by default.
- **Lists / detail / margin / not invoiced**: as in the table; depot restriction on all of them.

## The credit exposure design (module boundaries)

```
customer balance = opening balance + validated invoices − validated credit notes − validated, not bounced payments IN
                   └──── payments ────┘   └────────────── sales ──────────────┘   └──────────── payments ───────────┘
exposure         = balance + validated BLs not on a validated invoice (TTC) + this document's TTC
```

- **Sales owns** invoices, credit notes and BLs: `sales.SalesReceivables.customerParts(customerId, excludedInvoiceId)`
  (public API, one SQL on `sales_document`). For an invoice being validated, its own BLs are left out of the open
  deliveries (its TTC replaces theirs, nothing is counted twice).
- **Payments owns** opening balances and payments: `payments.CustomerPaymentTotals` (the payments module's first
  code, public) reads `opening_balance` and `payment` (`direction IN`, `status VALIDATED`, `instrument_status` not
  `BOUNCED`).
- **Who depends on whom.** Payments will need sales (a payment is allocated to a sales invoice; "invoice remaining" uses
  its TTC). If sales also called payments, the modules would depend on each other — a cycle Spring Modulith refuses.
  So the interface is in **sales**: `sales.CustomerPaymentParts` (`of(customerId)` → opening balance + payments in),
  and payments **implements** it. Arrow: payments → sales only — the same trick as `stock.StockMoveSourceResolver`
  (purchases → stock). `ModularityTests` is green.
- **Concurrency.** Two documents of the same customer validated at the same moment would both read the old exposure.
  `SalesCreditCheck` takes a per-customer advisory lock (`CompanyLocks`, `sales_credit_<customerId>`): the second waits
  for the first commit, then reads the new numbers.
- **Statements later (phase F)**: the customer statement can call `SalesReceivables` + `CustomerPaymentTotals` — the
  same two queries, so the limit check and the statement can never disagree.

## The controls, with numbers (all from the tests)

**Price control** (company `max_discount_pct` = 5, level Gros price of A = 150.00, a Commercial = no `price_override`):
- price 140 → 403 `PRICE_CHANGE_NOT_ALLOWED` `{levelPrice: 150, unitPriceHt: 140, field: lines[0].unitPriceHt}`;
- line discount 6 % → 403 `DISCOUNT_EXCEEDS_MAX` `{maxDiscountPct: 5}`; global 6 % → same on `globalDiscountPct`;
- 2 × 150 with 5 % + global 5 % → accepted: 2 × 150 × 0.95 = 285.00, global 14.25 → **270.75** HT;
- the owner (with the permission): price 140, discount 20 %, global 10 % → accepted;
- the level price changes to 155 after a draft was saved at 150: the validating user without the permission gets
  `PRICE_CHANGE_NOT_ALLOWED {levelPrice: 155}`; the owner validates.

**Below cost** (CMUP of A = 100.0000):
- 2 × 90.00 → net 180.00 / 2 = **90.0000** < 100 → owner: 409 `BELOW_COST_CONFIRMATION_REQUIRED`
  `{lines: [{netUnitPriceHt: 90.0000, unitCost: 100.0000, marginPerUnit: -10.0000}]}`; with `acceptBelowCost: true` → validated;
  margin endpoint: net 180.00 − cost 200.00 = **−20.00**;
- 105.00 with a 10 % global discount → 105.00 − 10.50 = **94.50** < 100 → refused; 112.00 with 10 % → 100.80 → fine;
- cashier (no cost view), level price 95 < 100 → 409 `BELOW_COST_NOT_ALLOWED {products: [{productId, productCode: "A"}]}`
  — even with `acceptBelowCost: true`; the answer contains no cost (checked: no `unitCost`, no `100.0`, no `margin`);
- a product never received (CMUP 0) is not checked.

**Credit limit** (customer C2, limit 2 000.00; opening balance 300.00; a validated cash payment 100.00; a bounced
cheque 500.00 — does not count):
- balance = 300 − 100 = **200.00**;
- BL1 5 × 150 + 19 % = 892.50 → exposure 200 + 0 + 892.50 = 1 092.50 ≤ 2 000 → OK;
- BL2 6 × 150 + 19 % = 1 071.00 → 200 + 892.50 + 1 071.00 = **2 163.50** > 2 000 → 409 `CREDIT_LIMIT_EXCEEDED`
  `{balance: 200.00, openDeliveries: 892.50, document: 1071.00, exposure: 2163.50, creditLimit: 2000.00, excess: 163.50}`;
  nothing written; the owner (`sales.credit_override`) validates it;
- invoice of BL1: BL1 is this invoice's → open deliveries = 1 071.00 (BL2 only), exposure 200 + 1 071 + 892.50 = 2 163.50;
- COMPTOIR with a limit of 10.00: a counter sale of 178.50 passes (never limited); a proforma is never checked.

**Stamp duty** (brackets valid from 2026-01-01: 0–300 at 0 %, 300–30 000 at 1 % min 5.00, ≥ 30 000 at 1.5 %; plus an
older table at 2 % and a future one at 5 %, both ignored):
- 10 × 100 = 1 000.00 + 190.00 = 1 190.00 → 1 % = **11.90** → TTC **1 201.90**;
- 3 × 100 = 300 + 57 = 357.00 → 1 % = 3.57 < min → **5.00** → TTC 362.00;
- 2 × 100 = 238.00 → 0 % bracket → 0.00 (a bracket applied: no flag);
- paid by card → 0.00, no flag; a company without brackets → 0.00 and `stampDutyNoBracket: true`.

**FEFO**: lots L1 5 (exp. 2027-01-31), L2 10 (2027-06-30), OLD 4 (expired 2025-01-01). A BL of 8 → split: L1 5 + L2 3
(two lines, renumbered, 80.00 HT). Then L3 3 (2026-12-31) received: 3 cartons of 2 → L3 3 + L2 3 = **1.5 cartons each**,
packaging kept, 60.00 HT. A BL of 20 → 409 `INSUFFICIENT_STOCK {availableQuantity: 3, expiredQuantity: 4}`.

**Totals** (A at 150, TVA 19 %, 2 pieces = 300.00 HT): normal customer TVA 57.00 / TTC 357.00; TVA-exempt customer,
IFU customer, IFU company → TVA 0, TTC 300.00. Proforma A 10 × 150 + B 2 cartons × 450 (TVA 9 %): 2 400.00 HT,
285.00 + 81.00 = 366.00 TVA, **2 766.00** TTC. Invoice of 2 BLs: 3 150.00 HT, 508.50 TVA, **3 658.50** TTC.

## PART 4 — tests

| Class | Tests | Proves |
|---|---|---|
| `sales.SalesFlowIntegrationTests` | 3 | proforma (level price, carton price, due date +30, totals, number, no stock) → convert → BL1 (SALE_OUT, cost 100 / 50, stock card shows BL number, proforma `derived`) → BL2 → not-invoiced (2) → invoice of both (3 lines, 3 658.50, `movesStock false`, stock unchanged, BL `invoicedBy`) → `DELIVERY_ALREADY_INVOICED` → `DELIVERY_INVOICED`, invoice `NOT_CANCELLABLE` → credit note return 3 (535.50, SALE_RETURN_IN at 100, stock +3, CMUP unchanged, `returnedQtyBase` 3) → `RETURN_EXCEEDS_INVOICED` (7 left) → financial credit note (59.50, no stock) → lists; direct invoice (payment method required, CHEQUE no stamp, 714.00, stock −4); cancel BL restores stock, reason required, `NOT_VALIDATED` twice; `INSUFFICIENT_STOCK` on a line → draft unchanged, **number not burnt**; drafts deleted, validated ones `NOT_DRAFT`; TVA exempt / IFU customer / IFU company |
| `sales.SalesControlsIntegrationTests` | 3 | price control with / without permission, max discount (line and global), `PRICE_NOT_DEFINED`, re-check at validation by the validating user (custom role); below cost both cases (no cost in the cashier's answer), global discount counted, margin, CMUP 0 not checked; credit limit (opening balance, payment, bounced cheque ignored, open deliveries, override, invoice's own BLs not counted twice, COMPTOIR exempt, proforma never checked) |
| `sales.SalesCounterAndAccessIntegrationTests` | 4 | counter sale (COMPTOIR, CASH, stock out, cost kept, stamp duty 11.90 / min 5.00 / 0 % bracket / card / no bracket flag, latest `valid_from` chosen, price control and stock for the cashier, chosen customer, `counterSale` filter); FEFO auto lots incl. split (base unit and 1.5 cartons), typed lot kept, `INSUFFICIENT_STOCK` with available / expired, lots endpoint (FEFO order, expired flag), no lot on a proforma; permissions (Caissier: counter only; Commercial: create / change / delete, never validate / cancel / counter / credit note; Magasinier reads); depot access (Commercial limited to PRIN: 5 calls on D2 documents → 404, list, `DEPOT_NOT_ACCESSIBLE`, D2 proforma as source → `INVALID_REFERENCE`, cashier counter in D2 → 403); company isolation (7 calls on company-2 documents → 404, empty lists, company-2 customer / product → `INVALID_REFERENCE`, company 2 numbering created on demand) |
| `sales.SalesRulesMigrationTests` | 2 | a throw-away database migrated to V12, two tenants "as the old CLI made them" (5 system roles + 1 custom), then migrated to the end: system codes from the names, custom role NULL, `sales.credit_override` exactly for OWNER + MANAGER of both tenants, other permissions kept, `max_discount_pct` 0, FORCE RLS back on; the CLI writes the system codes for a new tenant (+ credit_override on 2 roles) |
| `purchases.PurchaseLastPriceIntegrationTests` | 1 | supplier's latest (110, invoice) first, fallback to any supplier (120, `sameSupplier: false`), drafts and a cancelled reception ignored, other packaging / never bought → `found: false`, unknown product → `INVALID_REFERENCE` |
| `EndpointPermissionTests` (changed) | 1 | now also every `/api/sales` endpoint (validate, counter checked to be there) |
| frontend `purchases/purchases.test.tsx` (+1) | 1 | a new line gets the last purchase price (`95,5`), +1 keeps it, a carton never bought gets none (never the sales price), the 3 calls in scan order |
| frontend `stock/stock.test.tsx` (+1) | 1 | transfer lot list from `/stock/products/2/lots?depotId=7` (no `/stock/levels` call), "OLD · 01/01/2025 (4) · périmé", "L1 · 31/01/2027 (5)" |
| frontend `documents/documentLogic.test.ts` (+1) | 1 | no أفوار / أفاتير anywhere in ar.json; إشعار دائن للمورد, إنشاء إشعار دائن |

Two problems found by my own tests and fixed before the commit: (1) a test searched `q=Client%20C1` and the test HTTP client encoded the `%` again (the code was right, the test now searches `q=C1`); (2) the lot select of the transfer test is labelled "Lot / péremption ligne 1", not "Lot ligne 1" (test fixed). The sales code itself passed on the first run.

## Things noticed but NOT fixed

1. **Invoices from BLs are credit-checked too** (the prompt says "DELIVERY and INVOICE"). Their BLs are not counted
   twice, but a customer already over the limit can't be invoiced for goods he already has — refusing the invoice does
   not reduce the risk. Probably only BLs and direct invoices should be checked. To decide.
2. **A counter sale for a chosen customer raises his balance** until phase F records the payment (it is a direct invoice,
   paid at once in reality). The credit check sees it as debt. The pending item covers the payment.
3. **`sales_document` has no `company_tax_regime` snapshot** (purchases has one). The stored totals are right; the detail
   recomputes the TVA per rate and, for a validated document, uses "stored total TVA = 0" to know whether TVA applied.
   A column would be cleaner (a future migration).
4. **Frontend settings screen**: `maxDiscountPct` follows "PUT = whole object" (left out = 0). The current company
   screen does not send it, so saving company info there resets it to 0 — prompt 19 must add the field (like
   `allowNegativeStock` in report 15).
5. A proforma can be converted several times (no "already converted" guard); its detail lists every document made from it.
6. A credit note is not limited to the invoice remaining: a financial credit note could be larger than the invoice.
7. Tracked product with negative stock allowed: FEFO still needs real non-expired stock (else `INSUFFICIENT_STOCK`); a
   lot typed by the user is accepted even if expired.
8. A FEFO split of a packaging line whose parts are not a whole number of packages (3 decimals) writes those parts in
   the base unit at price / qty per package (4 decimals): a cent of difference on the line total is possible.
9. The price is re-checked at validation: if the level price changed after the draft, a user without
   `sales.price_override` must save the draft again (the proforma price is not "honoured" for him).
10. `stampDutyNoBracket` on an already validated invoice is recomputed with today's brackets for its date.
11. The last purchase price ignores the user's depots and is shown without `masterdata.cost.view` (a purchase price is
    not the CMUP; buyers see purchase prices on documents anyway).
12. A credit note returning goods may use any depot of the user (not forced to the invoice's depot).
13. The new error codes have no FR / AR texts in the frontend yet (sales screens: prompt 19).
14. `reports/` is in `.gitignore`, so this report is not in git (as before).

## In simple words: what happens when a BL is validated

1. **Lock.** The BL row is read with `SELECT … FOR UPDATE`: a second click waits, then sees "already validated".
2. **Checks on the document.** It must be a draft with lines, its depot active and allowed for the user; if it comes
   from a proforma, that proforma must still be validated (locked too).
3. **Snapshot.** The customer's current name, address, NIF… and price level are copied onto the BL: a later change of
   the customer never changes this BL.
4. **Price control.** For a user without `sales.price_override`: every price must be the price-level price and every
   discount ≤ the company maximum.
5. **Lots.** For products tracked by lot without a lot on the line, the system takes the lots that expire first (never
   expired ones), and splits the line if one lot is not enough.
6. **Totals.** Line totals, global discount, TVA per rate (0 for an exempt / IFU customer or an IFU company), TTC.
7. **Below cost.** Each line's net price per piece is compared with the average cost (CMUP). A manager is asked to
   confirm; a cashier / salesperson is refused (without seeing the cost).
8. **Credit limit.** What the customer owes (opening balance + invoices − credit notes − payments) + the BLs not
   invoiced yet + this BL must stay under his limit (unless `sales.credit_override`; COMPTOIR never limited).
9. **Number.** The next legal number BL-2026-000xx is taken from the numbering table (row locked).
10. **Stock.** One `SALE_OUT` move per line, through the stock module: the database trigger lowers the depot's stock
    (and refuses to go below 0); the move carries the CMUP, which is also kept on the line for margins.
11. **Status** VALIDATED + who / when. **COMMIT.**

All of this is ONE transaction: if step 10 says "insufficient stock", PostgreSQL throws everything away — the number
too (the next BL gets it, no hole), the lots chosen, the snapshot. The BL stays the draft it was.

## Files changed, in simple words

**Migration**
- `V13__sales_rules.sql`: role system codes, the new permission for existing owners / managers, the max discount.

**Platform**
- `Permission.java`: `sales.credit_override`. `access/SystemRole.java`: `systemCode()`.
- `onboarding/TenantOnboarding.java`: writes `system_code`.
- `settings/Company.java`, `CompanySettingsDto.java`: `maxDiscountPct`. `CompanyDirectory.java`: `currentMaxDiscountPct()`.

**Master data** (public doors for sales)
- `CustomerDirectory.java` (new): customer snapshot, price level, credit limit, terms, COMPTOIR.
- `ProductCatalog.levelPrice(...)`: the price-level price with the lookup rules; `PriceGridService.baseTimesQty` made public for it.

**Stock**
- `StockAvailability.java` (new, public): lots with stock in FEFO order + the FEFO plan.
- `query/StockQueries`, `StockQueryController`, `StockQueryDto`: FEFO uses it; new `/products/{id}/lots`.

**Purchases**
- `PurchaseLastPrices.java` (new), `PurchaseController` (`/last-price`), `PurchaseDto.LastPrice`.

**Payments**
- `CustomerPaymentTotals.java` (new, first code of the module): opening balance + payments of a customer.

**Sales**
- `CustomerPaymentParts.java` (interface payments implements), `SalesReceivables.java` (sales part of the balance).
- `stampduty/StampDutyRules.java` (brackets for a date), `StampDutyBracket` (2 getters).
- `document/`: entities `SalesDocument`, `SalesDocumentLine`, `SalesInvoiceDelivery` + repositories; `SalesDto`
  (JSON); `SalesAccess` (permissions); `SalesCalculations` (totals, net HT); `SalesPricing` (price / discount
  control); `SalesLotAssignment` (FEFO + split); `SalesBelowCost`; `SalesCreditCheck`; `SalesQuantities` (returns);
  `SalesDraftService`, `SalesValidationService`, `SalesCounterService`, `SalesReadService`, `SalesController`;
  `SalesMoveSources` (stock card names).

**Frontend**
- `i18n/ar.json` (credit note wording), `documents/ScanField.tsx` (async onProduct kept in order),
  `purchases/{types,api,purchaseDocument}.ts` + `PurchaseEditorPage.tsx` (last price), `stock/{types,api}.ts` +
  `TransferEditorPage.tsx` (lots endpoint), 3 tests.

**Docs**: `BLUEPRINT.md` (see PART 1 d).

**Tests**: `sales/*` (5 classes), `purchases/PurchaseLastPriceIntegrationTests`, `EndpointPermissionTests`.

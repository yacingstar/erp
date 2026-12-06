# 23 — Dashboard, reports and accountant exports (V19)

Status: **all checks green → committed on `feature/dashboard-reports`, merged `--no-ff` into `main`, branch deleted.**
(Commit `2386923` "Add dashboard, reports and accountant exports", merge `b44133f`.)

## Results in one table

| Check | Result |
|---|---|
| `.\mvnw -q compile` | exit 0 |
| `.\mvnw test` | **Tests run: 419, Failures: 0, Errors: 0, Skipped: 1 — BUILD SUCCESS** (403 before + 16 new; the skipped one is the opt-in performance test) |
| `npm run lint` (oxlint) | 0 warnings, 0 errors |
| `npm test` (vitest) | **27 files, 267 tests passed** (255 before + 12 new) |
| `npm run build` | OK, **no big-bundle warning**. chart.js is alone in the lazy chunk `SalesChart-*.js` (**151 kB, 53 kB gzip**), loaded only when the dashboard draws its chart. Largest chunk 403 kB (was 435 kB in report 22) |
| Performance (50 000 sales lines) | slowest screen **0.98 s** (TVA summary), slowest export **2.5 s** (payments journal, 5 000 rows) — details in PART 4 |
| Live run (dev DB, backend + Vite proxy, Python urllib) | V19 applied; dashboard, 5 reports, 5 exports, SPA routes all 200; anonymous 401. Samples saved: `reports/sample-journal-ventes.xlsx`, `reports/sample-tva.xlsx`. Servers stopped (8080 and 5173 free) |

**One migration: V19 (indexes only). One dependency added: `chart.js` 4.6.1** (frontend, MIT, exact version in
`package.json`): the prompt asked for one charting library. Nothing new in `pom.xml` (Apache POI 5.5.1, already used by
the import, has the streaming writer).

**`.gitignore` changed** (needed to commit at all): the rule `reports/` ignored EVERY folder named `reports`, so the new
`reports` code packages (backend, tests, frontend) were invisible to git. It is now `/reports/`: only the root folder
of these write-ups stays ignored, as before.

## Where the code lives (module boundaries) — the choice

**A new `reports` module that owns no table**, plus **one public read API in each module that owns the data**, where
the SQL lives (JdbcClient, as the BLUEPRINT says for reports):

| Module | New public class | What it reads (its own tables only) |
|---|---|---|
| sales | `sales.SalesReports` | sales report, margins, dashboard sales / per day / top 5, sales journal, TVA collected, totals per customer |
| purchases | `purchases.PurchaseReports` | purchase report, purchase journal, TVA deductible |
| stock | `stock.StockReports` | movements report, "below minimum" count, expiring lots |
| payments | `payments.PaymentReports` | cash in boxes, receivables (from the aging), payables due, cheques / traites due, cash journal, payments journal |
| platform | `platform.UserDirectory` | user names ("created by / validated by") |
| masterdata | `ProductCatalog.familyNames / productIdsOfFamily` | family names, the products of a family |
| reports | `Dashboard`, `ReportController`, `AccountingController`, `ReportExports`, `AccountingExports`, `XlsxSheet`, `ReportLabels` | nothing: permissions, putting the pieces together, JSON pages, .xlsx files |

Why: each query stays in the module that owns its tables, so "never another module's tables" holds (a family, a
customer or a user name comes through the owner's public API, never a SQL join across modules). The screens, POI and
the FR / AR labels stay in one place, out of sales / purchases / stock / payments. Nobody depends on `reports`, so
it can't create a cycle. `ModularityTests` passes (it now lists 9 modules).

Shared kernel additions: `shared.time.Period` (a period of Algiers dates, default = this month, at most 1 200 days),
`shared.web.ReportPage` (one page + the totals of ALL pages), `shared.security.DepotScope` (the SQL side of
`DepotAccess`).

**Scope, always**: every query runs in a read-only transaction (the dashboard is ONE transaction), always with
`company_id = current company`. For depot-bound documents (sales, purchases) it adds `depot_id IN (the user's
depots)` (the owner sees all). A depot filter that is not one of the user's depots → 403 `DEPOT_NOT_ACCESSIBLE`. Two
deliberate exceptions, both following the BLUEPRINT:
- **stock movements** show every depot of the company, like the other stock views (BLUEPRINT Group 5 "Depot access");
- **payments** have no depot. A cash box of another depot is left out of the dashboard and not found in the cash
  journal, as on the treasury screens.

Excel files of a user limited to some depots say so in a line « Dépôts : PRIN ».

### What counts (to be confirmed by the accountant)
```
sales      = VALIDATED invoices − VALIDATED credit notes, by document date. BLs and proformas never count (a BL becomes a
             sale with its invoice: counting both would count it twice)
purchases  = VALIDATED supplier invoices − credit notes (receptions never count, same reason)
net HT of a line   = line total × document total HT / subtotal HT (the global discount removed; adds up to the document)
TVA of a line      = document TVA × (line total × rate) / Σ (line total × rate) of the document (adds up exactly)
TTC in the report screens = HT + TVA ("TTC (hors timbre)": the stamp duty belongs to an invoice, not to a product;
             it is in the journals and the annual statement)
cost = round(qty_base × unit_cost kept at validation, 2); a financial credit note has no cost (it lowers sales only)
journals / TVA summary: TVA per rate recomputed like the printed invoice (base after global discount, largest
             remainder, round per rate); credit notes negative
```

## PART 1 — dashboard (`GET /api/dashboard`, one call)

A tile the user may not see is `null`: it is not computed and not sent. The frontend shows only the tiles it gets.

| Tile | Permission | Value | Opens |
|---|---|---|---|
| Ventes HT aujourd'hui | sales.view **or** reports.sales | HT, number of invoices | sales report of the day (reports.sales) / else the invoices list |
| Ventes HT du mois | same | HT from the 1st to today, « +20 % par rapport à l'an dernier » | sales report of the month |
| Même période l'an dernier | same | the same days one year earlier (1st → today's day; 29 Feb → 28 Feb) | sales report of that period |
| Marge du mois | reports.margins **and** masterdata.cost.view | margin, % | margin report of the month |
| Espèces en caisse | treasury.view | sum of the active cash boxes the user may see | Caisses |
| Créances clients | payments.view | customers' balance, « dont échu » | Créances (reports.finance) / else Relevés |
| Fournisseurs à payer sous 7 jours | payments.view | remaining of supplier invoices due today … +7 | Dettes fournisseurs / else Décaissements |
| Chèques / traites sous 7 jours | payments.view | in hand or deposited, due today … +7 (received; issued in the text) | Chèques / traites |
| Produits sous le stock minimum | stock.view | the SAME count as Stock > Niveaux « sous le minimum » (same query) | that screen, filter on (`?belowMin=1`, new) |
| Lots qui expirent sous 30 jours | stock.view | lots with stock and expiry today … +30, first date | Niveaux de stock |
| Chart + top 5 produits / clients | sales.view or reports.sales | sales HT per day (30 days); top 5 of the month by HT | sales report (link when reports.sales) |

"Échu" means strictly past the due date: the aging is read for the day before (its 0–30 bucket includes "due today").

**Chart library: Chart.js 4.6.1** (MIT). Only bar chart pieces are registered (tree-shaken). Lazy: `React.lazy` on
`reports/SalesChart.tsx`, the only file that imports it → own chunk **151 kB / 53 kB gzip**. Why not the others:
Recharts is bigger (SVG + d3 modules) and needs more work for RTL; uPlot is smaller but has no bar chart nor RTL
tooltips built in. RTL: in Arabic the time axis runs right to left (`x.reverse`), the amount axis stands on the
right, and tooltips use `rtl` / `textDirection: 'rtl'`. Numbers use `format/number.ts` (« 1 234,56 », Latin digits,
the report 14 rules). The configuration is a pure function (`chartConfig.ts`), tested without a canvas.

## PART 2 — reports (menu « Rapports », finally)

Every report has a period (default this month), « Regrouper par », filters, one page on screen (`page`, `size` ≤ 200)
with a **totals row computed by the server over all pages**, and « Exporter (Excel) » with the same filters and columns
(every row), headers in FR or AR from the user's language (`?lang=`), the Arabic sheet written right to left. The
dashboard links open a report with its filters in the URL (`?groupBy=…&from=…&to=…`).

| Screen | Endpoint | Permission | Group by | Filters | Columns |
|---|---|---|---|---|---|
| Ventes | `/api/reports/sales[.xlsx]` | reports.sales | jour, mois, client, produit, famille, dépôt, créé par, validé par | dépôt, client, famille | (code), group, (quantité + unité: by product), Nb documents, HT, TVA, TTC (hors timbre) |
| Marges | `/api/reports/margins[.xlsx]` | reports.margins + masterdata.cost.view | produit, famille, client | dépôt, client, famille | (code), group, (qté), CA HT, coût, marge, marge % |
| Achats | `/api/reports/purchases[.xlsx]` | **purchases.view** | fournisseur, produit, jour, mois | dépôt, fournisseur | like Ventes |
| Mouvements de stock | `/api/reports/stock-moves[.xlsx]` | reports.stock (values: + masterdata.cost.view) | produit, dépôt, type, jour, mois | dépôt, type, famille | (code), group, (unité), Nb mouvements, qté entrée / sortie / nette, (valeur entrée / sortie / nette) |
| Journal de caisse | `/api/reports/cash-journal[.xlsx]?accountId=` | reports.finance | — | caisse, période | date/heure, type (encaissement, dépense, « Écart de caisse », ouverture / clôture de session…), libellé, référence, tiers, entrée, sortie, solde, fond d'ouverture, attendu, compté, écart; solde au début / à la fin |

**Achats: purchases.view (choice).** The report only adds up documents the user can already open, in the same depots,
so it shows nothing new. A storekeeper who handles the purchases (Magasinier has purchases.view, no reports.*) can
use it; the « Rapports » area therefore also opens with `purchases.view`. reports.finance stays for receivables, aging,
cash journal and TVA.

Quantities of different products do not add up, so the stock report's totals row shows only the number of moves and
the values. In the stock report, the values are `null` without cost.view and the columns are not shown.

## PART 3 — accountant exports (`/api/reports/accounting/…`, reports.accounting_export)

Page Rapports > Export comptable: a month (default the current one), a year, one button per file, the TVA summary shown
on screen too. `?month=yyyy-MM` or `?from=&to=`; `?lang=fr|ar`.

| File | Columns |
|---|---|
| `sales-journal.xlsx` | Date, N°, Type (Facture / Avoir), Facture d'origine, Client, NIF, RC, AI (snapshot printed on the invoice), **HT x % per rate**, **TVA x % per rate > 0**, Droit de timbre, Total HT, Total TVA, Total TTC, Mode de paiement; credit notes NEGATIVE; totals row |
| `purchase-journal.xlsx` | Date, N° (ours), Type, Facture d'origine, **N° facture fournisseur, Date facture fournisseur**, Fournisseur, NIF, RC, AI, HT / TVA per rate, Droit de timbre, Total HT, Total TVA, Total TTC, Mode de paiement, TVA déductible (Oui / Non (IFU)) |
| `payments-journal.xlsx` (`direction=IN|OUT`, default both) | Date, N°, Sens, Tiers, Mode, N° chèque / traite, Banque, Échéance, État (en portefeuille / remis / encaissé / impayé), Montant, Compte, Factures réglées (« FA-2026-00003 (84,00) ; Solde initial (…) »); totals « hors impayés » for IN and OUT. Validated payments only (a bounced one keeps its row, marked Impayé) |
| `vat.xlsx` (+ JSON `vat`) | Taux, Base HT ventes, TVA collectée, Base HT achats, TVA déductible, Solde; Total; « TVA nette à payer » or « Crédit de TVA »; « Droit de timbre collecté (pour information) ». Deductible = only purchase documents validated while the company was NORMAL. **IFU company**: « Société soumise au régime de l'IFU : la TVA ne s'applique pas… », no table |
| `customers-annual.xlsx?year=` | Code, Client, NIF, RC, AI, Adresse (address + wilaya, CURRENT master data), Total HT, TVA, Droit de timbre, TTC (invoices − credit notes of the year); totals |

I added a few columns the prompt did not list, because without them the file can't be checked: « Facture d'origine »
(which invoice a credit note corrects), Total HT / Total TVA in the journals, « TVA déductible » in the purchase
journal, Droit de timbre in the annual statement (so HT + TVA + timbre = TTC). BLUEPRINT Accountant checklist: new line
**Accountant exports** with the requested text (+ the question in French).

## PART 4 — performance

**V19 indexes** (each one is explained in the migration):

| Index | For |
|---|---|
| `sales_document_report_idx (company_id, doc_date) WHERE VALIDATED AND INVOICE/CREDIT_NOTE` | sales report, journal, TVA, annual statement, dashboard |
| `purchase_document_report_idx` (same) | purchase report, journal, TVA deductible |
| `stock_move_company_date_idx (company_id, move_date)` | movements of a period, all products / depots |
| `payment_company_date_idx (company_id, payment_date) WHERE VALIDATED` | payments journal |
| `cash_session_company_account_opened_idx (company_id, treasury_account_id, opened_at)` | cash journal (sessions) |
| `stock_lot_company_expiry_idx (company_id, expiry_date) WHERE expiry_date IS NOT NULL` | expiring lots tile |

Lines are joined by `document_id` through the existing unique index `(document_id, line_no)`.

**Paging and streaming**: screens are paged with LIMIT / OFFSET; the totals come from one aggregate query. The journals
(sales, purchases, payments) are read **by chunks of 500 documents with a keyset** `(date, number, id) > last`
(constant memory, no open cursor) and written with POI **SXSSF** (100 rows in memory, the rest in a temporary file,
deleted at the end). The file headers are set only at the first byte written, so an error before that (404, 403) is
still a normal JSON answer. I turned off gzip of the temporary files: it was slower.

**Measure** (`ReportsPerformanceTests`, opt-in: `.\mvnw test -Dtest=ReportsPerformanceTests -Dperf=true`): one
company, 500 products, 200 customers, **5 000 invoices × 10 lines = 50 000 sales lines**, 50 000 stock moves, 5 000
payments allocated, all in one month (inserted by SQL in 12.7 s). Through the real HTTP chain (RLS on), Testcontainers
PostgreSQL 18 on this PC, nothing else running:

| Call | Time |
|---|---|
| sales by day / customer / product / family / validated by | 359 / 292 / 330 / 352 / 230 ms |
| margins by product / family | 188 / 125 ms |
| stock moves by product / day | 144 / 240 ms |
| cash journal / dashboard | 98 / 534 ms |
| **TVA summary (JSON) — slowest screen** | **975 ms** (it reads the whole sales + purchase journal) |
| sales.xlsx by product (first Excel call, includes POI warm-up) | 2 149 ms |
| margins.xlsx / stock-moves.xlsx | 329 / 1 118 ms |
| sales-journal.xlsx (5 000 rows, 256 KB) | 1 432 ms |
| **payments-journal.xlsx (5 000 rows, 229 KB) — slowest export** | **2 541 ms** |
| vat.xlsx / customers-annual.xlsx | 390 / 117 ms |

EXPLAIN: the journal and payments chunks use `sales_document_report_idx` / `payment_company_date_idx` (index scan +
incremental sort, < 1 ms per chunk). The month aggregates (sales lines, stock moves) are **seq scans**: in this
dataset the company and the month are the whole table, so reading it all is what PostgreSQL rightly chooses (20 ms /
13 ms). On a real database with many tenants and years, the new indexes give it the narrow way in. A first, noisier
run (with vitest running at the same time) was up to 2× slower; the table above is the clean run.

## PART 5 — tests

| File | Tests | Proves |
|---|---|---|
| `reports/ReportsIntegrationTests` (new) | 14 | **Dashboard values on a hand-checked dataset** (class comment: sales 1 600 HT / 1 784 TTC, margin 610 = 38,13 %, cash 84, receivables 1 600 of which 100 overdue, payables 71,40, cheque 200, 1 product below minimum, 1 expiring lot, 30 chart days, top 5); **tiles hidden without their permission**; **margins refused without cost.view** (screen and Excel), stock values null; **sales totals with credit notes subtracted** by product / customer / family / day / depot / validated by, filters, paging (totals of every page), bad groupBy / period → 400; margin report by product / customer / family; purchases count invoices not receptions; stock moves by type and type filter; cash journal (+ Excel); **Excel of the screens with the right FR headers and totals, Arabic headers + RTL**; **sales journal** (exact headers, credit note negative, per-rate totals, NIF snapshot, Arabic version); purchase and payments journals; **TVA summary of a NORMAL company** (JSON + Excel net 167,60) and **of an IFU company** (« la TVA ne s'applique pas »); **annual customer statement** (headers, per customer, totals); **tenant isolation** (another tenant: zeros, other cash box 404 on screen and Excel) |
| `reports/ReportScopeIntegrationTests` (new) | 1 | **depot scope** (a PRIN user sees 100 of 400, dashboard too, BLI filter → 403, its sales journal has one row and « Dépôts : PRIN »); **company scope** (a second company of the tenant sees none of it) |
| `reports/ReportsPerformanceTests` (new) | 1 (opt-in) | PART 4 |
| `ModularityTests`, `EndpointPermissionTests` | changed | `reports` module listed; every `/api/reports` endpoint needs a real permission code |
| `reports/reports.test.tsx` (new, vitest) | 11 | query params in a fixed order, empty filters left out; Excel / accounting URLs; filters read from the URL; « +20 % »; **tiles shown by permission** with their links (and the fall-back links); no tile → message; **chart in RTL** (axis reversed, y on the right, RTL tooltip, `dir="rtl"`, formatted amounts) and LTR in French; **Ventes builds the right request** from URL + « Regrouper par », totals row, **export button** with the same filters + `lang`; stock values hidden without cost.view; accountant links + IFU message in Arabic |
| `layout/menuEntries.test.ts`, `layout/menu.test.ts` | changed | 38 entries; Rapports entries by permission; the owner's areas now include Rapports |

Problems met on the way, all fixed: my tests first used wrong names (`VALIDATION_FAILED` instead of
`VALIDATION_ERROR`, `/totalTtc` instead of `/totals/totalTtc`); the stock test forgot that a back-dated invoice's stock
move is dated today; money strings use a non-breaking space (tests now use `formatMoney`); the fake backend must answer
the family tree with a list; a lint warning (a helper exported next to a component) → moved to `reportLogic.ts`.

## PART 6 — live run (dev database, demo owner 0550000001, through `http://localhost:5173/api`)

| Step | Answer |
|---|---|
| startup | `Migrating schema "public" to version "19 - report indexes"`, started in 30 s |
| `/api/dashboard` | 200, 341 ms: month 4 313,90 HT / 4 909,15 TTC (5 invoices), margin 913,90 (21,19 %), **cash 4 997,10** (= the CAISSE balance of report 22), receivables 4 702,05 of which 357,00 overdue, 1 product below minimum, top 5 SUC-1KG / CL-DEMO |
| sales by customer / product, margins, purchases, stock moves, TVA, cash journal | 200 each (37–228 ms); sales totals = dashboard month; TVA collected 595,25 = the TVA of the sales report |
| `sample-journal-ventes.xlsx`, `sample-tva.xlsx` | 200, `attachment; filename="journal-ventes-2026-11-01_2026-11-30.xlsx"`; checked inside: e.g. FA-2026-00001 HT 9 % 1 768,90 + HT 19 % 1 470,00 = 3 238,90, TVA 159,20 + 279,30 = 438,50, TTC 3 677,40 |
| sales.xlsx (AR), payments journal, annual statement | 200 |
| SPA `/app`, `/app/reports/sales`, `/margins`, `/accounting`, `/cash-journal` | 200 |
| anonymous `/api/reports/sales` | 401 |

No data was added to the dev database (read-only calls). I could not click through the screens in a real browser;
jsdom tests, the build and the calls above cover them. Please try it once in FR and once in AR:

```
docker compose up -d            # repo root
.\mvnw spring-boot:run          # backend\
npm run dev                     # frontend\ -> http://localhost:5173, login 0550000001
```
1. **Tableau de bord**: the tiles, the bar chart of 30 days, the two top 5. Click « Ventes HT du mois » → Rapports >
   Ventes, grouped by day, this month. Click « Produits sous le stock minimum » → Niveaux with « sous le minimum » on.
2. **Rapports > Ventes**: « Par Produit », « Par Client »…; filter a depot / a customer / a family; check the totals
   row; « Exporter (Excel) » → open the file (same columns, totals at the bottom).
3. **Rapports > Marges / Achats / Mouvements de stock / Journal de caisse**: same; the cash journal shows the session
   openings and closings with their « Écart ».
4. **Rapports > Export comptable**: choose November 2026 → the five files; the TVA table under them.
5. Switch to العربية: the chart's days run right to left, amount axis on the right; the Excel files have Arabic headers
   and open right to left.

## Things noticed but NOT fixed
1. **Rules to confirm with the accountant** (written above and in the code, not yet in the BLUEPRINT rules, only the
   checklist line asked): sales = invoices − credit notes (BLs excluded); report TTC without the stamp duty; deductible
   TVA by the document's regime snapshot; the « dont échu » definition. The annual statement uses the customer's
   CURRENT NIF / RC / AI / address (the journals use the invoice snapshot).
2. **TVA per rate is recomputed**, not stored: the documents store only `total_tva`. It uses the same rule as the
   printed invoice, and the tests check the sums, but a stored per-rate breakdown (v2.0 accounting) would be safer.
3. **Depot-limited accountant**: the exports follow the user's depots (and say so). An accountant who must see the whole
   company needs « tous les dépôts ».
4. **Journal de caisse needs treasury.view too** to list the cash boxes (`/treasury/accounts`); a user with
   reports.finance only gets an error in the select. The Gérant has both.
5. **IFU company that was NORMAL earlier in the month**: the summary looks at the CURRENT regime and then says "TVA does
   not apply" even for older documents of that month. Rare; to discuss with the accountant.
6. **Paging uses OFFSET**: fine for grouped reports (at most one row per product / customer / day); a very deep page of
   a huge report would be slower. The journals (the long lists) are export-only and use a keyset.
7. The **stock movements report** shows all depots on purpose (stock-view rule). If a client wants movement VALUES
   limited by depot, that is a BLUEPRINT decision.
8. **No accounting software format yet** (PC Compta, Sage…): the files are plain Excel until the accountant tells us
   the import format (checklist line).
9. Arabic texts of the screens (`ar.json`, ~170 keys) and of the Excel files (`ReportLabels`) are mine: they fall under
   the native-speaker review item.
10. `reports/` (this folder) is still ignored by git, so this report and the samples are not in git (as before). The
    `.gitignore` rule was narrowed only so the CODE folders named `reports` are committed.
11. `.\mvnw spring-boot:run` stopped via the task stop; the Testcontainers containers of the test runs are removed by
    Ryuk at JVM exit.

## Files changed, in simple words

**Backend**
- `V19__report_indexes.sql`: six indexes so every report query has a direct way in (company + period).
- `sales/SalesReports.java`: all sales figures (report rows, margins, dashboard numbers, journal, TVA, per customer).
- `purchases/PurchaseReports.java`: the same for purchases (report, journal, TVA deductible).
- `stock/StockReports.java`: movements report, below-minimum count, expiring lots.
- `payments/PaymentReports.java`: cash, receivables, payables due, cheques due, cash journal, payments journal.
- `platform/UserDirectory.java`: user names; `masterdata/ProductCatalog.java`: family names, products of a family.
- `shared/time/Period.java`, `shared/web/ReportPage.java`, `shared/security/DepotScope.java`: period, page + totals,
  depot condition.
- `reports/*` (new module): `Dashboard` + controller (tiles by permission), `ReportController` (5 reports, JSON and
  Excel), `AccountingController` + `AccountingExports` (5 accountant files), `ReportExports` (Excel of the screens),
  `XlsxSheet` (POI streaming writer with typed cells), `ReportLabels` (FR / AR texts), `ReportsAccess` (who sees what).
- Tests: `ReportsTestBase`, `ReportsIntegrationTests`, `ReportScopeIntegrationTests`, `ReportsPerformanceTests`;
  `ModularityTests`, `EndpointPermissionTests` updated.

**Frontend**
- `pages/DashboardPage.tsx`: the tiles, the chart (lazy), the top 5 tables.
- `reports/`: `api.ts` (calls, params, export URLs), `types.ts`, `chartConfig.ts` (chart options, RTL), `SalesChart.tsx`
  (the only chart.js import), `ReportPage.tsx` (the generic report screen), `ReportScreens.tsx` (the four reports),
  `CashJournalPage.tsx`, `AccountingExportPage.tsx`, `reportLogic.ts`, `reports.test.tsx`.
- `router.tsx`, `layout/menu.ts`: the « Rapports » area and its six screens; `stock/StockLevelsPage.tsx`: `?belowMin=1`.
- `i18n/fr.json`, `ar.json`: menus, dashboard, reports, exports. `package.json`: chart.js 4.6.1.
- **BLUEPRINT**: Accountant checklist line « Accountant exports ». **`.gitignore`**: `/reports/` instead of `reports/`.

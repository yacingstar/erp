# 16 — Purchases and stock screens, document editor, depot access, discount in cost

Status: **all checks green → committed on `feature/purchases-stock-frontend`, merged `--no-ff` into `main`, branch deleted.**
(Commit `6777d5a` "Add purchases and stock screens, document editor, depot access, discount in cost", merge `714a2ec`.)

## Results in one table

| Check | Result |
|---|---|
| `.\mvnw -q compile` | exit 0 |
| `.\mvnw test` | **Tests run: 163, Failures: 0, Errors: 0 — BUILD SUCCESS** (131 before + 32 new), 2 min 00 s |
| `npm run lint` (oxlint) | 0 warnings, 0 errors |
| `npm test` (vitest) | **21 files, 184 tests passed** (158 before + 26 new test functions; the vector file alone runs 26 cases) |
| `npm run build` | OK, **no big-bundle warning** (largest chunk 435 kB, unchanged; every new screen is its own lazy chunk, the editor ≈ 20 kB + shared blocks 24 kB) |
| Live flow through the Vite proxy (demo account) | all steps as expected (PART 6); both servers stopped, ports 8080 and 5173 free |

**No migration added. No dependency added** (frontend and backend: nothing new in `package.json` / `pom.xml`).

## PART 1 — backend fixes from report 15

| Item | What I did | Where |
|---|---|---|
| a) Depot access | New reusable check `shared.security.DepotAccess` (for sales too): `restriction()` (the user's depots, empty = owner = no limit) to filter lists, `requireReadable(depots…)` → **404 NOT_FOUND**, `requireUsable(depot, field)` → **403 DEPOT_NOT_ACCESSIBLE** `{field, depotId}`. Owners: always all depots (also a depot created after their login). | `DepotAccess.java` |
| | Purchases: list and "receptions not invoiced" filtered by the user's depots; get / update / delete / landed costs / validate / cancel → 404 for another depot; the depot of a new or changed document → 403; a source document (order of a reception, receptions of an invoice, invoice of a credit note) in another depot → `INVALID_REFERENCE` (the user can't see it). | `PurchaseReadService`, `PurchaseDraftService`, `PurchaseValidationService` |
| | Transfers: need BOTH depots — list shows a transfer only if both are the user's, reading → 404, `fromDepotId` / `toDepotId` → 403 on the field. Counts: same as purchases. | `StockTransferService`, `InventoryCountService` |
| b) Global discount in the unit cost | The global discount amount is spread over the lines in proportion to their line totals HT with the existing `Allocation.spread` (cents, largest remainders); net HT = line total − share; NORMAL `(net + landed) / qty_base`, IFU `(net + round(net × rate, 2) + landed) / qty_base`. BLUEPRINT unit cost rule updated with a worked example. | `PurchaseCalculations.unitCosts`, `PurchaseValidationService` |
| c) Below minimum | With `belowMin=true`, active products with `min_stock > 0` and **no** stock row are listed with quantity 0, for the filtered depot — or every active depot when no depot is filtered (my choice, see "noticed"). `ProductCatalog.StockKey` got `active`; `SqlArrays.bool` added. | `StockQueries.levels` |
| d) Due date | `dueDate` empty → `docDate + supplier.paymentTermsDays` (0 days = the document date), every purchase type. | `PurchaseDraftService.applyHeader` |
| e) BLUEPRINT | New section **"## Accountant checklist"** before "## 5. Non-code tasks": 12 questions in plain French (totals, TVA per rate, discount spread over the rates, stamp duty on cash invoices, brackets, IFU cost incl. TVA, global discount in cost, landed costs, return at CMUP, CMUP formula, CMUP on cancel, invoice numbering per depot). The two pending items added under "Pending hardening". | `BLUEPRINT.md` |

Worked example of b) (`PurchaseCostRulesIntegrationTests`): A 10 × 100.00 = 1000.00, B 30 × 50.00 = 1500.00, 5 % →
125.00 → shares A 50.00 / B 75.00; transport 200 by value A 80 / B 120 → **A (1000 − 50 + 80) / 10 = 103.0000**,
**B (1500 − 75 + 120) / 30 = 51.5000**. Remainder cent: 33.33 / 33.33 / 33.34 with 10 % → 3.33 / 3.33 / 3.34 → 30.0000 each.
IFU: 10 × 100, 5 % → (950.00 + 180.50) / 10 = **113.0500**.

## PART 2 — shared totals without drift

- `frontend/src/documents/totals.ts` (+ `decimal.ts`, exact decimals with BigInt — JS floats would make 2.345 → 2.34):
  a line-by-line copy of `DocumentTotals` + `Allocation`.
- **One file of vectors: `testdata/document-totals.json`** (repo root), 26 cases: every case of `DocumentTotalsTests`
  (HALF_UP 2.345 → 2.35, 99.9999 → 100.00, per-rate vs per-line TVA, remainder cent, 7.77 % awkward case, IFU / exempt,
  all stamp bracket boundaries, fixed stamp…), inputs and full expected outputs as **strings**.
- Read by **both** `DocumentTotalsVectorTests.java` (JUnit dynamic tests) and `documents/totals.test.ts` (vitest
  `it.each`). Outputs are compared as text, so even the scale ("357.00") must match.
- The expected values were produced by a third, independent implementation (a Python `Decimal` script, not kept in the
  repo) that also checked each hand-computed number of `DocumentTotalsTests` before writing the file.
- The server stays the source of truth: the editor shows the **preview** only while there are unsaved changes (tag
  "Aperçu"); after each save / validate it shows the server's totals and line totals.

## PART 3 — the reusable document editor (`frontend/src/documents/`)

| File | What it is |
|---|---|
| `useDocumentEditor.ts` | **The state of an editor page**: loads the document (or a new one), header in an antd Form + lines in React state, `dirty` (= the request that would be sent now ≠ the one of the loaded version), save (POST then `onCreated` → its URL; PUT = whole draft), validate, cancel, delete, server errors placed, leave guard |
| `LinesTable.tsx` | The lines: product, packaging select, lot + expiry (only for tracked products) or an existing-lot select (transfers), quantity, unit price HT, discount %, TVA (read only), line total, remove; extra columns; **Enter moves to the next input**, after the last one back to the scan field; a line with a server error is red with its message |
| `ScanField.tsx` | "Scanner / code": Enter → lookup; one result (or exact code / barcode) → added; several → a pick list; none → message. Codes scanned quickly are **queued**, never dropped |
| `editorLines.ts` | Pure: `addScanned` (+1 on the LAST line if same product AND packaging), `previewTotals` |
| `TotalsPanel.tsx` | HT brut, remise globale (x %), HT, TVA per rate (base + amount), timbre, TTC, "1 234,56 DA" |
| `DocumentActionBar.tsx` | Buttons by status + permission: save draft, Valider (saves first if needed → dialog with the **server** totals → "Numéro attribué : …"), Supprimer le brouillon, Annuler (reason required) |
| `documentErrors.ts` | Server error → header field / line row / alert (`lines[i].x`, `sourceLineId`, `productId` + lot) |
| `useLeaveGuard.ts` | "Abandonner les modifications ?" on in-app navigation (react-router blocker) + the browser question on close |
| `DocumentListPage.tsx`, `documentQuery.ts` | The document list: search, status (Tous / Brouillons / Validés / Annulés), dates, own filters, server paging + sort |
| `fields.tsx`, `dates.ts`, `productLookup.ts`, `DocumentStatusTag.tsx`, `types.ts` | Date / depot (user's depots) / supplier fields, lookup + product infos (packagings, tracking), status tag, `EditorLine` |

### How sales should reuse it (step by step)

1. `sales/types.ts` + `sales/api.ts` like `purchases/` (list, get, create, update, remove, validate, cancel).
2. `sales/salesDocument.ts`: `SalesHeader` (customer, depot, dates, payment method, global %…), `fromDetail(detail)`,
   `toRequest(docType, header, lines)` — copy `purchases/purchaseDocument.ts`.
3. `SalesEditorPage.tsx`: copy `PurchaseEditorPage.tsx`, keep the skeleton:
   `useDocumentEditor({ id, queryKey, invalidateKeys, load, create, update, remove, validate, cancel, idOf, fromDetail, initial, toRequest, headerFields, onCreated, onDeleted })`
   → `<DocumentActionBar …/>`, `<Form {...editor.formProps}>` header, `<ScanField onProduct={r => editor.setLines(prev => addScanned(prev, r, r.unitPriceHt).lines)} />`
   (sales DO use the lookup price: pass `r.unitPriceHt`; add `priceLevelId` to the lookup call), `<LinesTable …/>`,
   `<TotalsPanel …/>` with `previewTotals(lines, globalPct, stampRule)`; for a cash invoice the stamp rule is
   `{ kind: 'brackets', brackets }` (from `/settings/stamp-duty-brackets`), and the customer flags (exempt / IFU) go in
   `computeTotals` — `previewTotals` must then get them too (one more parameter).
4. `SalesListPage.tsx`: `<DocumentListPage queryKey fetchList columns filters …/>`.
5. Routes (`router.tsx`), menu entries (`layout/menu.ts`), texts (`fr.json` / `ar.json`, new error codes under `errors.`).
6. Tests: copy `purchases/purchases.test.tsx` (fake backend, `renderRoutes` for the leave guard).

## PART 4 — the screens

| Menu → screen | URL | Permission |
|---|---|---|
| Achats → Commandes / Réceptions / Factures fournisseurs / Avoirs fournisseurs | `/app/purchases/{orders,receipts,invoices,credit-notes}` | purchases.view (Nouveau: purchases.create, avoirs: purchases.credit_note) |
| the editor | `/app/purchases/{type}/{id or new}` | edit: purchases.create (avoir: credit_note); Valider: purchases.validate (avoir: credit_note); Annuler: purchases.cancel (commandes, réceptions) |
| Stock → Niveaux | `/app/stock/levels` | stock.view |
| → Fiche article | `/app/stock/card?productId=&depotId=&from=&to=` | stock.view (coût: masterdata.cost.view) |
| → Valorisation | `/app/stock/valuation` | stock.view **and** masterdata.cost.view (menu, route guard, backend) |
| → Transferts | `/app/stock/transfers`, `/app/stock/transfers/{id or new}` | stock.view; changes stock.transfer |
| → Inventaires | `/app/stock/counts`, `/app/stock/counts/{id or new}` | stock.view; changes stock.count (stock initial: + masterdata.cost.view) |
| Paramètres → Société | `/app/settings/company` | new switch "Autoriser le stock négatif", always sent |

- **List** (one page for the 4 types, the type switch changes the URL): status / supplier / dates / q (our number or the
  supplier's invoice number), tags (reception status, facture directe / depuis réceptions, retour / financier), TTC.
- **Commande**: validated → per line commandé / reçu / reste (base unit), tag non reçue / partielle / reçue;
  **Réceptionner** creates the reception draft at once (remaining quantity in the order line's packaging, its price,
  `sourceLineId`) and opens it.
- **Réception**: lot + expiry inputs for tracked products; **frais d'approche** panel on drafts (description, montant HT,
  transporteur, par valeur / par quantité; add / edit / delete, the server answers the recomputed document; locked while
  there are unsaved changes); link to its order; after validation "Coût unitaire" per line only with masterdata.cost.view.
- **Facture fournisseur**: n° + date of the supplier's invoice, mode de paiement, timbre typed, **Depuis réceptions**
  (multi-select of the supplier's validated, not-invoiced receptions; the server copies their lines at save) or
  **Directe** (lines + frais d'approche); validated → **Créer un avoir** (choose retour marchandise / financier).
- **Avoir fournisseur**: supplier → validated invoice of that supplier → type; the lines come from the invoice
  (retour: what can still be returned, product / packaging / lot fixed; financier: the invoice lines to correct).
- **Niveaux**: filters dépôt, famille (tree), sous le minimum, q; rows below the minimum highlighted; lots + expiry
  under the row (expired in red); link to the stock card.
- **Fiche article**: product by the scan field, dépôt, dates; date, depot, mouvement, document (link), lot, entrée,
  sortie, **solde** (running balance), unit cost with the permission; opening / closing balances.
- **Transferts**: same editor blocks, both depots (same depot refused before sending), existing lot of the source depot.
- **Inventaires**: INITIAL (counted qty + unit cost, needs cost view) / COUNT (counted qty; after validation attendu +
  écart, coloured); quantities in the base unit; no cancel.
- Everything FR + AR (≈ 300 new keys each, same keys in both, checked by the existing test), RTL by antd.

## PART 5 — tests

| File | Tests | Proves |
|---|---|---|
| `backend …/DocumentTotalsVectorTests.java` | 26 | the Java calculator gives exactly the shared vectors (as text) |
| `backend …/purchases/DepotAccessIntegrationTests.java` | 1 | a Gérant limited to PRIN: 11 calls on D2 documents (purchases, transfer, count: get / put / delete / validate / cancel / landed costs) → 404; lists and "not invoiced" only show PRIN; new / moved document, transfer to D2, count in D2 → 403 `DEPOT_NOT_ACCESSIBLE` on the right field; a D2 order as source → `INVALID_REFERENCE`; his own depot still works; the owner sees all (incl. a depot created after his login) |
| `backend …/purchases/PurchaseCostRulesIntegrationTests.java` | 5 | the worked example (103.0000 / 51.5000, CMUP too); remainder cent (30.0000 × 3); IFU with discount (113.0500); due date = date + 30 days, typed date kept, 0 days = doc date; below minimum with products never received (PRIN 2 rows, all depots 5, D2 3, archived / no minimum excluded, without the filter unchanged) |
| `IntegrationTestBase` | — | `createUser(…, depotId)`: a user limited to one depot |
| `frontend documents/totals.test.ts` | 30 | the 26 shared vectors + float trap (1.005 → 1.01), spread, bad input |
| `frontend purchases/purchases.test.tsx` | 12 | **scan adds a line, +1 on same product + packaging, other packaging / product = new line**, not found message, focus back on the scan field; **keyboard flow** (Enter: qty → price → discount → next line → scan field); live preview "Aperçu"; **leave guard**; **QUANTITY_EXCEEDS_REMAINING on the 2nd line row** (red, message, PUT body); DEPOT_NOT_ACCESSIBLE in Arabic (RTL); **validate dialog with the server totals → number shown**; validate with unsaved changes saves first; cancel needs a reason; **order → reception draft** (36 left = 3 cartons, POST body, navigation); **unit cost column only with masterdata.cost.view**; buttons by permission |
| `frontend documents/documentLogic.test.ts` | 9 | `addScanned` +1 rule; preview counts NaN as 0; error mapping (`lines[i]`, INSUFFICIENT_STOCK on product + lot with formatted quantities, header fields, alert); **every purchase / stock error code exists in FR and AR**; reception from order (cut to 3 decimals), credit note lines (retour / financier) |
| `frontend settings/companySettings.test.tsx` | 2 | **saving company info keeps `allowNegativeStock: true`**; switching it off sends `false` |
| `frontend stock/stock.test.tsx` | 3 | below-min rows highlighted, filter sent, lots + expired; transfer: same depot refused before sending, no price inputs; validated COUNT shows expected / difference (−3, +2), read only |
| `frontend layout/menuEntries.test.ts` (changed) | +2 | Achats 4 entries with purchases.view; Valorisation only with masterdata.cost.view; the "8 entries" count became 17 |

Notes: antd's input ignores a second Enter until the key is released, so the test helper sends keyDown **and** keyUp
(a real scanner does too). Two real problems were found by the tests and fixed: the scan field dropped a code typed
while the previous lookup was running (now queued), and the editor refetched the detail it had just received (the
detail key starts like the list key; now excluded).

## PART 6 — live check (dev database, demo account, through the Vite proxy)

Backend started (`Started BackendApplication in 13.8 s`, 12 migrations validated), `npm run dev`; everything via
`http://localhost:5173` with the demo account:

| Step | Answer |
|---|---|
| `GET /app/purchases/orders`, `/app/stock/levels`, `/app/stock/transfers/new`, `/app/purchases/receipts/1` | 200 (the SPA) |
| login | 200, Propriétaire Démo, 1 depot |
| supplier `LIVE16-151359` (30 days), product with minimum 50 + carton of 12 | 201 |
| order 5 cartons × 1 200,00 (no due date typed) | draft: docDate 2026-11-14 → **dueDate 2026-12-14**, TTC 7 140,00 |
| validate | **BC-2026-00001**, NOT_RECEIVED |
| reception from the order line, 2 cartons | qtyBase **24**, price 1 200 taken from the order |
| validate | **BR-2026-00001**, unit cost **100.0000** (1 200 / 12) |
| another reception of 4 cartons (3 left) | **409 QUANTITY_EXCEEDS_REMAINING**, remainingQtyBase 36 |
| order | PARTIALLY_RECEIVED, received 24, remaining 36 |
| stock level | **24 PCS**, min 50, belowMin true (and in `belowMin=true`) |
| CMUP (`product.costPrice`) | **100.0000** |
| stock card | PURCHASE_IN 24, balance 24, BR-2026-00001, unit cost 100 |
| valuation | total 2 400,00 |

**Demo data created** (real rows in the dev database, not removed — documents can't be deleted once validated):
suppliers `LIVE16-151339`, `LIVE16-151348`, `LIVE16-151359` (the first two from script runs that stopped on a bug of my
check script, before any product / document), product `LIVE16-151359` with a carton, order BC-2026-00001, reception
BR-2026-00001 (24 PCS in PRIN). The demo user's last-login time changed. Both servers stopped by port.

**I could not click through the screens in a real browser.** They are checked by the jsdom tests, the build and the
calls above — please try the scenario below once in FR and AR.

## Try it (developer scenario)

```
docker compose up -d                 # repo root
.\mvnw spring-boot:run               # backend\  (terminal 1)
npm run dev                          # frontend\ (terminal 2) -> http://localhost:5173, login 0550000001
```
1. **Données de base**: a supplier "F1" (délai de paiement 30 jours); a product `RIZ5` with a carton of 12 and a minimum
   stock of 50; a second product with "Suivi par lot" + "Péremption".
2. **Achats → Commandes → Nouvelle commande**: supplier F1, leave the due date empty. In "Scanner / code" type `RIZ5` +
   Enter (a line), Enter again with the same code → quantity 2. Choose "Carton" in the line, quantity 5, price 1200, press
   Enter to move through the inputs: the totals change as you type ("Aperçu"). **Enregistrer le brouillon** → the due
   date is the date + 30 days. **Valider** → the dialog shows the totals → the number BC-… appears.
3. On the validated order: **Réceptionner** → a reception draft opens with 5 cartons. Change to 2, add the tracked product
   with a lot number and an expiry, add "Transport 1 000,00 par valeur" in Frais d'approche (save first). **Valider**.
   Try a second reception of 4 cartons → the line turns red: "La quantité dépasse le reste à recevoir… reste 36".
4. Back on the order: reçu 24 / reste 36, tag "Partielle".
5. **Factures fournisseurs → Nouvelle facture**: F1, "Depuis réceptions", pick the reception, enregistrer → the lines
   appear; type the supplier's invoice number + date, timbre 25,00; **Valider**. Enter the same supplier number on another
   invoice → message under the field. On the invoice: **Créer un avoir** → Retour marchandise.
6. **Stock → Niveaux**: RIZ5 24 PCS, highlighted (below 50); "Sous le minimum" also lists products never received
   (quantity 0). Open the lots of the tracked product. **Fiche article**: the moves with the running balance.
   **Valorisation** (owner / Gérant only): 24 × CMUP.
7. **Stock → Paramètres → Dépôts**: create a second depot. **Transferts → Nouveau**: from PRIN to the new depot, scan RIZ5,
   quantity 10, Valider; the levels show both depots. Try more than in stock → "Stock insuffisant…" on the line.
8. **Inventaires → Nouvel inventaire** (Inventaire): PRIN, RIZ5 counted 12 → Valider → attendu 14, écart −2.
9. **Paramètres → Société**: switch "Autoriser le stock négatif", save, reload: it stays.
10. Switch to **العربية**: everything right-to-left. Leave an editor with unsaved changes → "Abandonner les modifications ?".
11. Depot access: give a Gérant access to one depot only (`user_access.depot_id`), log in as him: the other depot's
    documents are not in the lists, its URL says "Élément introuvable".

## Things noticed but NOT fixed

1. **Depot access is not applied to stock views** (levels, stock card, valuation, FEFO): a user limited to depot A still
   sees depot B's stock. The prompt asked for documents; seeing other depots' stock is often wanted (a salesperson
   checks stock elsewhere). To decide; `DepotAccess.restriction()` is ready for it.
2. **"Below minimum" without a depot filter** lists a missing product in EVERY active depot (the minimum is per product,
   not per depot). A shop depot that never stocks a product will always show it. A per-depot minimum would fix that.
3. **A user's depot list is fixed at login** (`CurrentUser.depotIds`): a depot given later needs a new login (owners are
   not concerned: they are never limited).
4. **Due date**: computed at every save when empty, and then sent back by the screen; if the user changes the supplier
   afterwards, the due date of the first supplier stays. Clear the field to recompute.
5. **Purchase lines get no default price** (the lookup's price is a SALES price). A "last purchase price" endpoint would
   help the buyer.
6. Landed costs are sent one by one (each answer is the whole document), so they are locked while the document has
   unsaved changes ("Enregistrez d'abord vos modifications").
7. Transfers pick an existing lot from the levels list of the source depot (one request per tracked product, searched by
   code): fine for a few lines; a "lots of a product in a depot" endpoint would be cleaner.
8. The supplier select searches 20 suppliers at a time; the carrier of a landed cost shows its name with one extra
   request per carrier.
9. The validate dialog shows the totals but no line summary; validating with unsaved changes saves first (two requests).
10. Date filters of the lists use the document date; the stock card filters by move date (= validation moment, report
    15 remark 4).
11. The product list still has no default-price column (report 14 remark 1) and the Arabic texts are mine: **please have
    a native speaker review the new `ar.json` parts** (documents, purchases, stock, errors). "Avoir" is written أفوار.
12. `reports/` is in `.gitignore`, so this report is not in git (as before).
13. Windows / Git: `index.css` had CRLF line endings; Git normalizes it (warning only).

## Files changed, in simple words

**Backend**
- `shared/security/DepotAccess.java` (new): "may this user use this depot?" — lists, 404 for reading, 403 for using.
- `purchases/document/PurchaseReadService.java`: lists and "not invoiced" filtered by the user's depots; get checks it.
- `PurchaseDraftService.java`: depot check on find / save; source documents must be in the user's depots; due date default.
- `PurchaseValidationService.java`: depot check on validate / cancel (not on the locked source documents); unit costs with the discount.
- `PurchaseCalculations.java`: `unitCosts` / `globalDiscountShares` — the global discount lowers the unit cost.
- `stock/transfer/StockTransferService.java`, `stock/count/InventoryCountService.java`: the same depot checks (transfers: both depots).
- `stock/query/StockQueries.java`: below minimum also lists products without a stock row.
- `masterdata/ProductCatalog.java` (`StockKey.active`), `shared/persistence/SqlArrays.java` (`bool`).
- Tests: `DepotAccessIntegrationTests`, `PurchaseCostRulesIntegrationTests`, `DocumentTotalsVectorTests`, `IntegrationTestBase` (user limited to a depot).

**Shared**: `testdata/document-totals.json` — the test vectors read by both test suites.

**Frontend, new**
- `documents/` — the reusable editor blocks (table in PART 3) + `decimal.ts` / `totals.ts` (the calculator copy) + tests.
- `purchases/` — `types.ts`, `api.ts`, `purchaseDocument.ts` (converters, reception from order, credit note from invoice), `PurchaseListPage`, `PurchaseEditorPage`, `LandedCostsPanel`, `ReceptionStatusTag`, tests.
- `stock/` — `types.ts`, `api.ts`, `StockLevelsPage`, `StockCardPage` (+ `documentLink.ts`), `ValuationPage`, `StockDocumentListPages` (transfers, counts), `TransferEditorPage`, `CountEditorPage`, tests.
- `format/date.ts` (dates as 01/03/2026), `settings/companySettings.test.tsx`.

**Frontend, changed**
- `router.tsx` (purchases and stock routes with permission guards), `layout/menu.ts` (+ `alsoRequires` for Valorisation) and its test.
- `settings/CompanyPage.tsx` + `masterdata/types.ts`: the "Autoriser le stock négatif" switch, always sent.
- `i18n/fr.json`, `ar.json`: ≈ 300 keys each (same keys in both). `index.css`: red error lines, below-minimum rows.
- `test/render.tsx`: `renderRoutes` (a data router for the leave guard).

**Docs**: `BLUEPRINT.md` — unit cost rule with the global discount + worked example; "Accountant checklist"; two pending items.

## In simple words

**Why the totals are written twice and still can't differ.** The screen must show the totals while you type, without
asking the server at every key. So the calculation is copied in TypeScript. A copy can drift: someone changes a rounding
rule in Java and forgets the TypeScript. To stop that, the examples (inputs + expected cents) live in ONE file that both
test suites read. If one side changes alone, its tests fail at once. And after saving, the screen shows the server's
numbers anyway.

**Why money uses BigInt in the browser.** JavaScript numbers are binary: 2.345 is really 2.344999… and rounds to 2.34,
while Java's BigDecimal gives 2.35. The copy counts in whole "units" (234 500 thousandths…) like BigDecimal does.

**How the editor knows you changed something.** It builds the request it would send now and compares it with the
request of the version it loaded. Same text = nothing to save. That one rule drives the "unsaved changes" question,
the preview tag, and whether "Valider" must save first.

**Why the depot check is in `shared`.** Purchases, transfers, counts and (next) sales all ask the same question; one
small class answers it the same way everywhere: a document of another depot simply "does not exist" for you (404), and
choosing a depot you don't have is refused with a clear message (403).

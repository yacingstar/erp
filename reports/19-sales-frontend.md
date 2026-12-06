# 19 — Sales screens, counter screen, print menu, company settings fields (V15)

Status: **all checks green → committed on `feature/sales-frontend`, merged `--no-ff` into `main`, branch deleted.**
(Commit `365411f` "Add sales screens, counter screen, print menu, company settings fields (V15)", merge `4cc6935`.)

## Results in one table

| Check | Result |
|---|---|
| `.\mvnw -q compile` | exit 0 |
| `.\mvnw test` | **Tests run: 359, Failures: 0, Errors: 0 — BUILD SUCCESS** (353 before + 6 new), 2 min 39 s |
| `npm run lint` (oxlint) | 0 warnings, 0 errors |
| `npm test` (vitest) | **23 files, 221 tests passed** (187 before + 34 new). A first full run had 10 tests time out (each the first test of its file, 40–100 s: the machine was overloaded, as in report 17); the rerun alone: all green |
| `npm run build` | OK, **no big-bundle warning** (largest chunk 435 kB, unchanged; SalesEditorPage 17 kB, CounterPage 12 kB, SalesListPage 3 kB: own lazy chunks) |
| Live run (compose incl. Gotenberg, backend, Vite proxy, curl) | V15 applied (`Migrating schema "public" to version "15 - capital and arabic descriptions"`), counter sale + ticket, AR invoice with Arabic designations; both PDFs saved; servers stopped (8080 and 5173 free) |

**One migration: `V15__capital_and_arabic_descriptions.sql`. No dependency added** (nothing new in `pom.xml` /
`package.json`).

## PART 1 — backend

| Item | What I did |
|---|---|
| a) V15 | `company.capital_social NUMERIC(18,2)` (CHECK ≥ 0), printed in the A4 header « Capital social : 1 000 000,00 DA » (Arabic: « رأس المال الاجتماعي : … دج ») when set; in GET/PUT `/api/settings/company` (`capitalSocial`, whole-object rule: left out = none). `description_ar TEXT` on `sales_document_line` and `purchase_document_line`: set at save (product's Arabic name, or the source line's), **taken again at validation** for lines typed on the document (a line copied from another document keeps that line's snapshot, like the French description). AR pages print it, falling back to the French name; bilingual pages print the Arabic name under the French one; FR pages never. In the line DTOs as `descriptionAr`. No back-fill (old lines keep printing the French name) |
| b) Proforma global discount | `SalesPricing.checkGlobal`: a BL / direct invoice made from a validated proforma may keep the proforma's global discount (unchanged) without `sales.price_override`; changed = normal rule |
| c) Cancelled print | Sales documents and purchase orders print when cancelled: their number + big « ANNULÉ / ملغى » watermark + notice « Document annulé – sans valeur » (texts in `LegalMentions`) instead of 409 |
| d) `companyTaxRegime` | In `SalesDto.Detail` (validation snapshot, or the current regime on a draft) |
| e) Credit confirmation | With `sales.credit_override`, going over the limit needs `acceptCreditLimitOverride: true` (validate body and counter body), else 409 `CREDIT_LIMIT_CONFIRMATION_REQUIRED` with the same numbers as `CREDIT_LIMIT_EXCEEDED` |
| f) Exposure | `GET /api/sales/customers/{id}/exposure` (sales.view **or** sales.counter): opening balance, invoices, credit notes, payments, balance, open deliveries, credit limit (null for COMPTOIR / no limit), available, plus price level (id + name), payment terms, tax regime, TVA exemption. New `SalesExposure` computes it and the credit check now uses it (same numbers on the screen and in the check) |
| g) | compose: PostgreSQL `127.0.0.1:5432:5432`; root `.gitignore`: `.vscode/` |
| h) BLUEPRINT | New section « ## Arabic review (native speaker) »: ar.json texts, legal mentions, print labels, Arabic amount-in-words grammar (101, 1001, counted noun, duals, centimes), product Arabic names. Also updated: company print settings (capital), snapshot row (description_ar), proforma prices honoured (global discount), credit limit (confirmation + exposure endpoint), PDF row (cancelled watermark), accountant checklist (capital now printed) |
| **extra** | **`GET /api/sales/settings`** (sales.view or sales.counter or purchases.view): `maxDiscountPct`, `documentLanguage`, `taxRegime`, today's stamp duty brackets. Not asked, but needed: a salesperson / cashier / buyer can't read `/api/settings/company` (platform.settings.edit), yet the screens need the discount cap, the default print language and the brackets for the live preview |

## PART 2 — sales screens (menu Ventes)

| Menu → screen | URL | Permission |
|---|---|---|
| Ventes → Proformas / Bons de livraison / Factures / Avoirs | `/app/sales/{proformas,deliveries,invoices,credit-notes}` | sales.view (Nouveau: sales.create, avoirs: sales.credit_note) |
| the editor | `/app/sales/{kind}/{id or new}` | edit: sales.create (avoir: sales.credit_note); Valider: sales.validate (avoir: credit_note); Annuler: sales.cancel (proformas, BL) |
| Ventes → Vente comptoir | `/app/sales/counter` (full screen) | sales.counter |

- **Lists** (the shared `DocumentListPage`): type switch, status, customer, depot, dates, q (number or customer name);
  invoices: « Toutes / Comptoir / Hors comptoir » + payment method column; tags (vente comptoir, directe / depuis BL,
  retour / financier).
- **Editor** (the shared blocks: `useDocumentEditor`, `ScanField`, `LinesTable`, `TotalsPanel`, `DocumentActionBar`):
  - customer select + **side panel** (price level, payment terms, credit limit, balance, open BL, available — red when negative);
  - scan uses the customer's level (`lookup?priceLevelId=`); a packaging or customer change takes the level price from the price grid;
  - **without `sales.price_override`**: price in a read-only input and **sent empty** (the server fills the level / source price, so a changed level price never makes the save fail); line discount red above `maxDiscountPct`, global discount refused above it (hint « Remise maximale : 5 % »); with the permission: free;
  - TVA-exempt / IFU customer and IFU company mentions; the preview has no TVA for them;
  - invoice: payment method required, stamp duty shown when CASH (live preview with today's brackets), warning when `stampDutyNoBracket`; direct or « depuis bons de livraison »;
  - margin column + document margin (« estimée » for drafts) only with masterdata.cost.view (`/margin`);
  - links: proforma of a BL / invoice, invoice of a BL, documents made from this one; lot / expiry column after validation.
- **Actions**: proforma → Créer BL / Créer facture (`/convert`); BL → **Facturer** (dialog: the customer's validated,
  not-invoiced BLs, the current one ticked → invoice draft); invoice → Créer un avoir (retour marchandise: what can
  still be returned; financier); cancel proforma / BL with a reason; ticket button on counter-sale invoices.
- **Validation dialogs** (`SaleConfirmations.tsx`, shared with the counter): BELOW_COST_CONFIRMATION_REQUIRED (table
  price / cost / margin, « Valider quand même » → `acceptBelowCost`), BELOW_COST_NOT_ALLOWED (products only),
  CREDIT_LIMIT_CONFIRMATION_REQUIRED (numbers, « Valider quand même » → `acceptCreditLimitOverride`),
  CREDIT_LIMIT_EXCEEDED (numbers, no button). The flags add up (below cost, then credit limit → both on the last
  call). INSUFFICIENT_STOCK, EXPIRED_LOT, PRICE_CHANGE_NOT_ALLOWED, DISCOUNT_EXCEEDS_MAX on the line row (prices,
  rates and dates formatted). All 17 new codes in FR + AR.
- **Print menu** (`documents/PrintMenu.tsx`): main button = company default language; arrow: Français / العربية /
  Bilingue (+ « sans prix » on BL and purchase orders); opens the PDF in a new tab. On every sales document and on
  purchase orders.

## PART 3 — counter screen: keyboard shortcuts

| Key | Action |
|---|---|
| Entrée (scan field, always focused) | add the product / +1 on its line (anywhere in the list) |
| F2 | choose another customer (dialog; « Revenir au client comptoir ») |
| F4 | next payment method (Espèces → Chèque → Virement → Carte → À terme) |
| F9 | Encaisser |
| Échap | empty the sale (after confirmation) |

- Lines: designation, − / + (never below 1), price, total, delete. Big total TTC; « Montant reçu » + « À rendre »
  live when CASH. The chosen customer is shown in orange with its credit position.
- Depot: the user's one; with several, chosen once and remembered in `localStorage` (`erp.counter.depot.<company>`,
  wrapped in try/catch).
- Encaisser → `POST /api/sales/counter` (prices sent empty: level price of the customer) → « Vente FA-… enregistrée »
  + change to give, the ticket opens in a new tab (if the browser blocks it: an « Ouvrir le ticket » button), screen
  reset, focus back on the scan field. Same confirmation dialogs; stock errors on the line. No payment features.
- Full screen: its own route (no side menu), header with company, depot, language switch, user, « Quitter la caisse ».

## PART 4 — Paramètres > Société

New fields: Capital social, Remise maximale sans autorisation, Langue des documents imprimés, and the logo (PNG /
JPEG ≤ 500 KB checked at once, upload multipart, preview, delete). `settings/companyRequest.ts` builds the PUT with
**every** field (form value, else the loaded one): allowNegativeStock, maxDiscountPct (empty → 0), documentLanguage,
capitalSocial (empty → null).

## PART 5 — tests

| File | Tests | Proves |
|---|---|---|
| backend `sales/SalesScreensBackendIntegrationTests` | 6 | capital kept by settings + printed (FR / AR, removed when null, negative refused); `/sales/settings` readable by seller / buyer, 403 otherwise; Arabic snapshot at save, taken again at validation, frozen after (product renamed), AR page uses it, FR has no Arabic, bilingual both, credit note copies it, purchase order too; proforma global discount 8 % > max 5 % kept by a seller (276,00 HT), 9 % refused, without proforma refused; cancelled BL and order print with « ANNULÉ » + number; `companyTaxRegime` snapshot / current; credit: exposure numbers before / after documents (available 700 → 343 → −192,50), owner gets CONFIRMATION_REQUIRED then validates with the flag, seller refused even with the flag, invoice of a BL moves its amount from open BL to balance, counter sale for a limited customer needs the flag, COMPTOIR no limit (cashier may read), other company 404, no permission 403 |
| backend changed | — | `SalesControlsIntegrationTests` (owner confirms), `PrintingIntegrationTests` (cancelled BL prints) |
| `sales/sales.test.tsx` | 20 | price read only + sent empty without permission, typed with it; discount cap (line red, global refused, no PUT); exposure panel values; TVA-exempt + IFU company preview; stamp warning; margin only with cost view; each dialog (below cost → `acceptBelowCost`; below cost then credit → both flags; credit exceeded and below-cost refused: no button, one call); stock / expired lot / price / discount errors on the line; all codes FR + AR; print default language + menu + sans prix; proforma → BL; Facturer (2 BLs); avoir retour (1,5 left); cancel BL in Arabic (RTL) |
| `sales/counter.test.tsx` | 9 | logic (+1 anywhere, change to the cent); scan add / +1 / − + / total; **F9 with change to give, POST body, ticket opened, reset**; F4 → Carte (no amount field) + below-cost re-send; stock error on the line; several depots remembered; Esc; Arabic RTL |
| `settings/companySettings.test.tsx` | +4 | saving keeps all fields (no read-only field sent); emptied capital → null, max discount → 0; max > 100 refused; logo too large / GIF refused, PNG uploaded (multipart) + preview, delete |
| `layout/menuEntries.test.ts` | +1 / changed | Ventes entries by permission; 22 entries |

## PART 6 — live run (dev database, demo account, through `http://localhost:5173`)

| Step | Answer |
|---|---|
| `/app/sales/counter`, `/app/sales/invoices` | 200 (the SPA) |
| login | Propriétaire Démo, depot PRIN |
| `/sales/settings` | max discount 0, FR, NORMAL, no brackets |
| settings PUT (whole object) | capital 1 000 000 set, the other fields kept |
| counter sale (COMPTOIR, 2 × Produit live 151359) | **FA-2026-00002**, 357,00 TTC, CASH, counterSale → `reports/sample-ticket.pdf` (200, application/pdf, 25 831 bytes, 1 page) |
| invoice CL-DEMO (2 × Sucre 95 + 1 × Produit live 150, TERM) | **FA-2026-00004**, 385,60 TTC, Arabic snapshots → `reports/sample-invoice-ar-2.pdf` (200, 56 862 bytes): Arabic designations « سكر أبيض 1 كغ », « زيت المائدة 1 لتر », capital social, amount in words |

**Dev data created / changed (validated documents can't be deleted):** company capital social 1 000 000 (change it
in Paramètres > Société); Arabic names on products LIVE16-151359 and SUC-1KG; counter sale FA-2026-00002; invoice
**FA-2026-00003 with « ??? » Arabic designations** (my first script sent the Arabic names through the Windows console
code page; the names were fixed and FA-2026-00004 made again, but FA-2026-00003 keeps its broken snapshot — it prints
correctly in French); invoice FA-2026-00004. Stock of the two products went down accordingly.

I could not click through the screens in a real browser: they are checked by the jsdom tests, the build and the calls
above — please try the scenario below once in FR and AR.

## Try it (proforma → BL → invoice → avoir → counter sale)

```
docker compose up -d            # repo root
.\mvnw spring-boot:run          # backend\
npm run dev                     # frontend\ -> http://localhost:5173, login 0550000001
```
1. **Paramètres > Société**: Remise maximale 5, Langue Bilingue, Capital social, a logo. Save, reload: all kept.
2. **Ventes > Proformas > Nouvelle proforma**: customer CL-DEMO → the side panel shows level, terms, balance,
   available. Scan SUC-1KG twice → 2 × 95,00. Valider → PF-…. **Imprimer (Bilingue)**.
3. On the proforma: **Créer BL** → the BL draft opens with the lines; Valider (if the customer has a limit and you are
   the owner, the credit dialog asks « Valider quand même »). Try a quantity above the stock → red line.
4. On the BL: **Facturer** → tick it (and other open BLs) → invoice draft; choose « Mode de paiement » Espèces →
   the stamp duty line appears; Valider → FA-…. Print AR: Arabic designations.
5. On the invoice: **Créer un avoir** → Retour marchandise → the lines with what can be returned; Valider.
6. Log in as a Commercial (no price_override): prices are read only, a discount of 6 % is red, global 6 % refused.
7. **Ventes > Vente comptoir**: scan a product twice (qty 2), F4 to see the payment methods (back to Espèces), type
   the amount received → « À rendre »; **F9** → « Vente FA-… enregistrée », the ticket opens, the screen is empty
   again. F2 → another customer (orange). Esc → empty the sale. Switch to العربية: right to left.

## Things noticed but NOT fixed

1. **FA-2026-00003** in the dev database has « ??? » Arabic designations (my script's mistake, see PART 6).
2. Validated lines from before V15 have no Arabic snapshot (no back-fill): they print the French name.
3. The 80 mm ticket does not print the capital social (A4 only) nor Arabic designations unless printed in AR / bilingual.
4. Amounts in Arabic PDFs end with « DZD » in the totals (existing template), while the capital says « دج ».
5. The editor takes level prices from the price grid (`masterdata.view`); a user without it gets the price only from
   the scan / the server after saving (all system roles that sell have masterdata.view).
6. The counter ticket opens with `window.open` after the server answer; a strict popup blocker may block it (then
   the « Ouvrir le ticket » button appears).
7. The counter's payment method is a choice only: no payment / cash session is recorded yet (phase F, as planned).
8. The invoice payment method is required in the form already at « Enregistrer le brouillon » (the server only needs
   it at validation): simpler for the user, a little stricter than the API.
9. Arabic texts (≈ 230 new keys) are mine: listed for the native-speaker review (new BLUEPRINT section).
10. The full vitest run can time out on a busy machine (first test of each file); a rerun alone is green.
11. `reports/` is in `.gitignore`: this report and the sample PDFs are not in git (as before).

## Files changed, in simple words

**Backend**
- `V15__capital_and_arabic_descriptions.sql`: the capital column and the two Arabic description columns.
- `platform/settings/Company`, `CompanySettingsDto`, `CompanyDirectory`: capital in the settings and in the print
  header; `currentDocumentLanguage()`.
- `printing/*` + templates + css: cancelled watermark, capital line, Arabic designation per language.
- `sales/document/SalesExposure` (new): the customer's credit position, used by the endpoint AND the credit check.
- `SalesCreditCheck`: the confirmation step for users with credit_override. `SalesPricing`: proforma global discount.
- `SalesDocumentLine`, `SalesDraftService`, `SalesValidationService`, `SalesReadService`, `SalesDto`, `SalesPrintModel`,
  `SalesController`, `SalesAccess`, `SalesCounterService`: Arabic snapshot, tax regime in the detail, exposure and
  settings endpoints, the new flag, cancelled print.
- `purchases/document/*`: Arabic snapshot on purchase lines, cancelled orders print.
- `masterdata/CustomerDirectory`: `priceLevelName()`.
- Tests: `SalesScreensBackendIntegrationTests` (new), two tests updated.

**Frontend**
- `sales/` (new): `types`, `api` (+ `useSalesSettings`), `salesDocument` (converters), `exposure` + `ExposurePanel`,
  `SaleConfirmations`, `SalesListPage`, `SalesEditorPage`, `CounterPage`, `counterLogic`, tests.
- `documents/`: `PrintMenu` + `print.ts` (new); `useDocumentEditor` (validate with flags + error intercept);
  `LinesTable` (read-only price, discount cap); `ScanField` / `productLookup` (price level, large size); `fields`
  (`CustomerSelect`, depot select clearable); `editorLines` (tax flags in the preview); `documentErrors` (EXPIRED_LOT
  on its line, formatted prices / dates).
- `settings/CompanyPage` + `companyRequest.ts`: the new fields, the logo, the whole-object PUT.
- `purchases/PurchaseEditorPage`: print menu on orders. `router.tsx`, `layout/menu.ts`: sales routes and menu.
- `i18n/fr.json`, `ar.json`: sales, counter, print, settings texts and 17 error codes (same keys in both).
- `test/render.tsx`: `me` option (several depots).

**Infrastructure / docs**: `compose.yaml` (PostgreSQL on 127.0.0.1), `.gitignore` (.vscode/), `BLUEPRINT.md`.

## In simple words

**Why the price is sent empty for a salesperson.** The server already knows the right price (the customer's level).
If the screen sent the number it shows, a price changed by the manager five minutes ago would make the save fail.
Sending nothing means « take the level price »: the save always works and the price is always the allowed one.

**Why the confirmation dialogs resend the request.** The server is the judge: it computes the cost, the customer's
debt and the limit at the moment of validation. When it says « confirm », the screen shows its numbers; if the user
agrees, the same request goes again with a flag (« I saw it »). The server checks again, so nothing is trusted from
the browser.

**Why the counter screen has its own page.** A cashier scans fast and never uses the menu: one big field always ready,
the keys F2 / F4 / F9 / Échap, the total in big letters, and after each sale the screen is empty again.

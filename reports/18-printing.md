# 18 — PDF printing FR / AR with Gotenberg, amounts in words, logo, sales fixes (V14)

Status: **all checks green → committed on `feature/printing`, merged `--no-ff` into `main`, branch deleted.**
(Commit `f30ce06` "Add PDF printing FR/AR with Gotenberg, amounts in words, logo, sales fixes (V14)", merge `e646107`.)

## Results in one table

| Check | Result |
|---|---|
| `.\mvnw -q compile` | exit 0 |
| `.\mvnw test` | **Tests run: 353, Failures: 0, Errors: 0 — BUILD SUCCESS** (176 before + 177 new: 163 amount-in-words cases, 14 others), 3 min 06 s |
| `docker compose up -d` | `erp-gotenberg-1` started, `GET http://127.0.0.1:3000/health` → `{"status":"up", chromium up}` |
| App start on the dev database | `Successfully validated 14 migrations`, `Migrating schema "public" to version "14 - printing and sales fixes"`, `Started BackendApplication in 26.8 s`. Stopped afterwards (port 8080 free) |
| Demo invoice | `FA-2026-00001`, TTC 3 677,40 DZD → `reports/sample-invoice-fr.pdf`, `sample-invoice-ar.pdf`, `sample-invoice-bilingual.pdf` (each 200, application/pdf, 1 page) |
| Frontend | not touched (no frontend check needed) |

**Gotenberg version: `gotenberg/gotenberg:8.40.0-chromium`** — the latest 8.x (2026-11-05), "chromium" variant = Chromium
only, no LibreOffice (smaller, we only convert HTML). Note: Gotenberg 9.x exists since 2026-11-06 (9.5.0 today); the
prompt asked for 8.x.

**Dependencies added** (both said in `pom.xml`):
- `spring-boot-starter-thymeleaf` (main, version from Spring Boot): the HTML templates of the documents.
- `org.apache.pdfbox:pdfbox` **3.0.8** (test only): reads the text / images of the generated PDFs in the tests.
- No dependency for Gotenberg itself: the backend calls it with Spring's `RestClient` (already there); the test
  container uses Testcontainers' `GenericContainer` (already there).
- Fonts added to the repo (not a Maven dependency): Noto Sans + Noto Naskh Arabic, Regular + Bold, SIL OFL 1.1
  (`backend/src/main/resources/print/fonts/`, license files + README next to them).

## PART 1 — fixes from report 17

| Item | What I did |
|---|---|
| a) Credit check | `SalesCreditCheck.applies`: DELIVERY or DIRECT invoice (`movesStock`) only. An invoice made from BLs is no longer checked. BLUEPRINT "Credit limit" row rewritten. The existing test now proves: invoice of BL1 validated by the Vendeur although over the limit; a direct invoice refused (balance 1 092,50 + open BL 1 071,00 + 178,50 = 2 342,00 > 2 000) |
| b) Tax regime snapshot | V14: `sales_document.company_tax_regime` (CHECK NORMAL/IFU), back-filled for VALIDATED and CANCELLED rows from their company; new CHECK "not a draft ⇒ snapshot present". Set at validation (`doc.companyTaxRegime(...)` before the totals). The detail uses it (`SalesReadService.noTva`) instead of the "total TVA = 0" guess; drafts use the current regime |
| c) Proforma once | New `SalesConversions`: `PROFORMA_ALREADY_CONVERTED` (409, `{proformaId, documents:[{id, docType, status, number}]}`) when another non-cancelled document comes from the proforma — at save (convert, or a BL / invoice typed with `sourceDocumentId`; drafts count) and again at validation under the proforma lock (validated ones count) |
| d) Financial credit note | `SalesQuantities.checkCreditAmount`: TTC ≤ invoice TTC − TTC of the invoice's other validated credit notes (both kinds), else `CREDIT_EXCEEDS_INVOICE` (409, `{invoiceId, invoiceTtc, creditedTtc, remainingTtc, documentTtc}`), at save and at validation |
| e) Expired lots | `SalesLotAssignment.requireNotExpired` after the FEFO choice: `EXPIRED_LOT` (409, `{field, lineNo, productId, productCode, lotId, lotNumber, expiryDate}`) for any line leaving from a lot expired before today (Algiers), typed or not. Saving the draft is still allowed |
| f) Proforma prices | `SalesPricing.checkLine(..., proformaLine)`: a line whose source is a line of the validated proforma may keep that line's unit price AND discount (both unchanged) without `sales.price_override`, at save and at validation. Rule written in BLUEPRINT ("Proforma prices honoured") |
| g) Credit note depot | `SalesDto.Request.depotId` is no longer `@NotNull`: a CREDIT_NOTE without depot takes the invoice's depot (I did it for both kinds of credit notes: the column is NOT NULL and the depot only matters for a goods return); other documents → `VALIDATION_ERROR` `{depotId: "obligatoire"}` |

## PART 2 — printing infrastructure

### Gotenberg (compose.yaml)

```yaml
gotenberg:
  image: gotenberg/gotenberg:8.40.0-chromium
  command: ["gotenberg", "--chromium-disable-javascript=true", "--chromium-allow-list=^file:///tmp/.*"]
  ports: ["127.0.0.1:3000:3000"]
```
- JavaScript off and Chromium may only read the files of the request (no internet, no other file): a customer name
  can't make the server fetch something.
- Port bound to **127.0.0.1** only: the backend on the dev machine reaches it, the network does not. In production the
  backend is in the same Docker network and the `ports` entry is removed.
- Backend config `erp.gotenberg.url: ${ERP_GOTENBERG_URL:http://localhost:3000}`, `erp.gotenberg.timeout: 30s`.
  Gotenberg down / too slow → **503 `PRINT_UNAVAILABLE`**.
- Tests: `GotenbergTestContainer` starts the SAME image with the SAME command (bean in `TestcontainersConfiguration`);
  `GotenbergImageTests` reads `../compose.yaml` and fails if the tag or options ever differ, or if the tag is not exact.

### New module `printing` (Spring Modulith)

```
printing/                      public API
  DocumentPrinter     a4(PrintDocument, PrintLanguage) / ticket(...) → PDF bytes; html(...) for template work
  PrintDocument       what sales / purchases give: kind, draft, number, dates, party (SNAPSHOT), lines, totals...
  PrintLanguage       FR, AR, BILINGUAL; fromParam("fr|ar|bilingual") (else 400 on "lang")
  AmountInWords       french(BigDecimal), arabic(BigDecimal) — pure Java
  LegalMentions       ALL legal texts FR + AR, in one place
  PdfResponse         the HTTP answer: application/pdf, inline, filename, no-store
printing/internal/             not visible to other modules
  GotenbergClient     multipart POST /forms/chromium/convert/html
  PrintView           the formatted model the templates see
  PrintLabels         ordinary labels FR + AR (column titles...)
  PrintFormat         "1 234,56", prices 2–4 decimals, quantities "1,5", dates dd/MM/yyyy (Latin digits)
```
Dependencies: sales → printing, purchases → printing, printing → platform (company header). `ModularityTests` updated
(8 modules) and green. `DocumentPrinter` is not `@Transactional`: the header is read in its own short transaction and
no database connection is held while Gotenberg works.

### Templates — how they are built and how to change one

```
backend/src/main/resources/
  templates/print/layout.html     shared fragments: lbl(key), txt(text), watermark, company, doc, party, lines, summary, bottom
  templates/print/document.html   A4 page = the fragments in order + page footer (CSS page margin boxes)
  templates/print/ticket.html     80 mm counter ticket, same model and fragments
  print/print.css, print/ticket.css   the look (A4 margins 12/16 mm, colors, bilingual rules)
  print/fonts/*.ttf               embedded fonts (sent to Gotenberg with every page)
```
- Variables in a template: `v` = the document (`PrintView`, already formatted — read it with `v.number()`,
  `v.lang().ar()`...), `t` = labels (`t.fr('totalHt')`, `t.ar('totalHt')`), `mentions` = fixed legal texts.
- **Change a word / column title**: `PrintLabels` (both languages). **Change a legal text**: `LegalMentions` only
  (then tell the accountant: it is in the checklist). **Change the look**: `print.css`. **Add a section**: add a
  fragment to `layout.html`, the data to `PrintView` (filled in `DocumentPrinter.view`), and insert it in
  `document.html`. `lbl(...)` prints FR, AR or both automatically.
- Languages: `lang=fr` (LTR), `ar` (`<html dir="rtl">`, Noto Naskh Arabic, footer mirrored), `bilingual` (French label
  `/` Arabic label in text lines; Arabic under French in titles, column heads, totals). Numbers and fiscal ids are in
  `.num` (always left to right), free text (names, addresses, designations) in `dir="auto"` spans so "12 rue …" stays in
  order in an Arabic page. Latin digits everywhere.
- Page footer: "<company> · <title> <number>" and "Page n / N" ("صفحة" in Arabic) with CSS `@page` margin boxes.
- Default language when `lang` is left out: `company.document_language`.

### Amount in words

`AmountInWords.french` / `.arabic`: dinars + centimes, rounded HALF_UP, 0 to 999 999 999 999 999 999,99. French:
traditional spelling (vingt et un, soixante et onze, quatre-vingts / quatre-vingt-un, deux cents / deux cent un,
deux cent mille, deux cents millions, mille, un million **de** dinars, zéro dinar, un centime). Arabic: feminine 3–10,
أحد عشر / اثنا عشر, counted noun by the last two digits (دينار واحد، ديناران، دنانير، دينارا، دينار), construct dual (مائتا
دينار، ألفا دينار). 1234,56 → « mille deux cent trente-quatre dinars et cinquante-six centimes » / « ألف ومائتان وأربعة
وثلاثون دينارا وستة وخمسون سنتيما ». Tested: 163 cases (all those asked: 0, 1, 21, 71, 80, 81, 91, 100, 200, 1000,
1 000 000, centimes, the largest amount, out of range).

### Logo and document language (company settings)

V14: `company.logo BYTEA`, `logo_content_type` (CHECK png/jpeg, both NULL or both set, ≤ 512 000 bytes),
`document_language TEXT NOT NULL DEFAULT 'FR'` (CHECK FR/AR/BILINGUAL).

| Method | Path | Answer | Permission |
|---|---|---|---|
| POST | `/api/settings/company/logo` (multipart `file`) | 200 `{contentType, size}`; 413 `FILE_TOO_LARGE` `{maxBytes: 512000}`; 400 `UNSUPPORTED_FORMAT`; 400 `EMPTY_FILE` | platform.settings.edit |
| GET | `/api/settings/company/logo` | the image (its content type), 404 `NOT_FOUND` if none | platform.settings.edit |
| DELETE | `/api/settings/company/logo` | 204 | platform.settings.edit |

PNG / JPEG are recognized by their first bytes (file name and browser type are not trusted). The settings PUT never
touches the logo.

**For prompt 19 — `PUT /api/settings/company` is "whole object"; the screen must send these fields:**
- `documentLanguage` (NEW, `FR` / `AR` / `BILINGUAL`; left out = FR) — in the GET answer too;
- `maxDiscountPct` (from report 17, still not sent by the screen: left out = 0);
- the GET answer also has `hasLogo` (read-only); the logo uses the 3 endpoints above.

## PART 3 — documents and endpoints

| Method | Path | Documents | Permission |
|---|---|---|---|
| GET | `/api/sales/documents/{id}/pdf?lang=fr\|ar\|bilingual&prices=true\|false` | Facture, Bon de livraison, Facture proforma, Avoir (A4) | sales.view |
| GET | `/api/sales/documents/{id}/ticket?lang=` | counter-sale invoice, 80 mm, one page as long as needed | sales.view |
| GET | `/api/purchases/documents/{id}/pdf?lang=&prices=` | Bon de commande (to send to the supplier) | purchases.view |

- Answer: `200 application/pdf`, `Content-Disposition: inline; filename="FA-2026-00001.pdf"` (draft:
  `brouillon-<id>.pdf`), `Cache-Control: no-store`.
- Same rules as reading the document: this company's, a depot of the user (else 404 `NOT_FOUND`), the permission
  above (else 403). `lang` invalid → 400 `VALIDATION_ERROR`.
- VALIDATED = official document. DRAFT = big diagonal "BROUILLON" (and "مسودة") on every page, no number, plus
  "Document non validé – sans valeur légale". CANCELLED = 409 `NOT_PRINTABLE`. Ticket of a non-counter invoice = 409
  `NOT_A_COUNTER_SALE`. Purchase documents other than ORDER = 409 `NOT_PRINTABLE`.
- `prices=false` changes only delivery notes and purchase orders (no price / amount / total / words); default true.
- Content: company header (logo, legal name + legal form printed once, trade name, address, phone, e-mail, RC, NIF, NIS,
  AI, RIB / bank), title + number + date, due date (invoices, proformas), depot (BL, BC), references (proforma of a BL,
  BLs of an invoice), customer / supplier block from the SNAPSHOT columns (tested: customer renamed after validation →
  the PDF keeps the old name and NIF), lines (code, designation, lot / expiry, qty, unit, P.U. HT, discount % column only
  if a line has one, TVA %), TVA per rate, global discount, stamp duty line only when > 0, totals, payment method,
  amount in words, legal mentions, notes, signature boxes ("Reçu par" on a BL), footer with page numbers. A document
  without TVA (exempt / IFU) has no TVA column nor breakdown.
- Legal mentions (`LegalMentions`, added to the BLUEPRINT accountant checklist): IFU company « Non assujetti à la TVA –
  régime de l'impôt forfaitaire unique (IFU) » (from the document's snapshot, tested: still printed after the company
  goes back to NORMAL); TVA-exempt customer « Client exonéré de TVA : vente en exonération de la TVA »; IFU customer
  « Client soumis au régime de l'IFU : TVA non facturée »; credit note « Avoir sur la facture N° … »; « Mode de
  règlement »; « Droit de timbre »; amount-in-words sentences per document type.

## PART 4 — tests

| Class | Tests | Proves |
|---|---|---|
| `printing.AmountInWordsTests` | 163 | French numbers and amounts (hyphens, "et", plural s of vingt / cent, mille, million de), Arabic numbers and amounts (forms, dual, construct), big amounts, out of range |
| `GotenbergImageTests` | 1 | compose.yaml and the tests use the same exact image + options, port bound to 127.0.0.1 |
| `sales.PrintingIntegrationTests` | 6 | invoice FR / AR / bilingual (number, snapshot name + NIF after a rename, company ids, totals 1 442,28, stamp 14,28, words, "Page 1 / 1", Arabic present for ar / bilingual, none in fr; company default language; bad lang); draft watermark FR / AR, no number; BL with / without prices; proforma (prices=false ignored); credit note mention; counter ticket (1 page, AR, refused for another invoice); purchase order draft / validated / without prices, reception refused, cancelled BL refused; IFU / exempt mentions; logo (limits 512 000 / 512 001, GIF, not an image, empty, PNG then JPEG, image in the PDF, Gérant 403, delete); permissions (Magasinier ok, buyer without sales.view 403, cashier without purchases.view 403, not logged in 401), depot-limited user 404, other company 404 |
| `sales.SalesFixesIntegrationTests` | 6 | b, c, d, e, f, g above with numbers (e.g. invoice 357,00 → 2 × 160 = 380,80 refused; return 178,50 + financial 119,00 → 59,50 left, 71,40 refused at validation, exactly 59,50 accepted) |
| `sales.SalesTaxRegimeMigrationTests` | 1 | V14 on a V13 database with a NORMAL and an IFU company: validated + cancelled back-filled, drafts NULL, defaults, FORCE RLS back, new CHECKs work |
| `sales.SalesControlsIntegrationTests` (changed) | — | the credit test now expects rule a) |
| `ModularityTests` (changed) | — | 8 modules (printing) |

The PDFs made by the tests are also written to `backend/target/print-samples/` (handy to look at a template change).

Problems met and fixed during the work: Spring's `MultipartBodyBuilder` needs Reactive Streams (not on the classpath)
→ multipart body built by hand; in bilingual mode the stacked labels broke the inline lines and the empty signature box
spilled onto a blank page 2 → inline "FR / AR" labels + `break-inside: avoid`; "SARL SARL" (legal form already in the
name); Latin addresses reordered in Arabic pages → `dir="auto"`.

## PART 5 — verification on the dev database

- `docker compose up -d`: Gotenberg up. App started (V14 applied), stopped afterwards.
- With the demo owner (0550000001, password from report 12), through the real API, I **added to the dev database**:
  fake company header values (trade name "Démo Gros", address, phone, RC / NIF / NIS / AI / RIB "0000…", bank "Banque
  Démo" — only the empty fields; change them in the settings screen), a Gros price 150 on "Produit live 151359",
  product SUC-1KG "Sucre blanc 1 kg" (TVA 9 %, price 95), supplier F-DEMO + a validated reception of 50 @ 80, customer
  CL-DEMO "Supérette El Amel" and invoice **FA-2026-00001** (10 × 150 + 20 × 95 − 5 %, global discount 2 %, cheque):
  HT 3 238,90, TVA 438,50, TTC 3 677,40.
- Saved: `reports/sample-invoice-fr.pdf`, `reports/sample-invoice-ar.pdf`, `reports/sample-invoice-bilingual.pdf`.

## Things noticed but NOT fixed

1. **Capital social** is a mention of the invoice decree (D.E. 05-468) and the company table has no such column; asked
   in the accountant checklist line. Also "fax" is not there.
2. **Global discount from a proforma** is not honoured (rule f covers line price and line discount only, as asked): a
   proforma with a global discount above `max_discount_pct` can't be converted by a user without `sales.price_override`.
3. The V14 back-fill uses the company's regime **at the time V14 runs** (as asked); a company that changed regime
   before would get a wrong snapshot on its old documents (no such data in dev).
4. Arabic amount in words: "101", "1001"… are written "مائة وواحد دينار" (simple form; the strict grammar would be
   "مائة دينار ودينار"). To be checked by an Arabic-speaking accountant with the other texts.
5. A **cancelled** BL / proforma can't be printed at all (409); maybe later a print with an "ANNULÉ" watermark.
6. The line designation is the French name snapshot; the product's Arabic name is not on the line (no snapshot of it),
   so an Arabic document shows French designations.
7. `SalesDto.Detail` does not expose `companyTaxRegime` (purchases do); the frontend may want it later.
8. Stamp duty with no bracket: nothing printed (the duty is 0); the screen already shows `stampDutyNoBracket`.
9. `company.logo_path` (V1) is now useless (the logo is in `company.logo`); left in place.
10. In the dev compose, **PostgreSQL is still published on 0.0.0.0:5432** (Gotenberg is on 127.0.0.1 only).
11. Gotenberg 9.x exists; moving to it is a later decision (new tag in compose.yaml + `GotenbergTestContainer`).
12. The demo invoice's product is the old test product "Produit live 151359" (the only one with stock); `.vscode/`
    (not mine) is untracked and was left out of the commit.
13. `reports/` is in `.gitignore`, so this report and the sample PDFs are not in git (as before).

## Files changed, in simple words

**Infrastructure**
- `compose.yaml`: new `gotenberg` service, exact tag, hardened, 127.0.0.1 only.
- `backend/pom.xml`: Thymeleaf starter (templates), PDFBox (tests).
- `application.yaml`: `erp.gotenberg.url` / `timeout`.
- `.gitattributes`: `*.ttf` and `*.pdf` are binary.
- `V14__printing_and_sales_fixes.sql`: tax regime snapshot + back-fill, logo columns, document language.

**Printing module (new)** — `printing/*`: the printer service, the model other modules fill, the language, the
amount in words, the legal texts, the HTTP answer; `internal/*`: Gotenberg client, formatted view, labels, number
format. Resources: `templates/print/{layout,document,ticket}.html`, `print/{print,ticket}.css`, `print/fonts/*` (+ OFL
licenses, README).

**Platform**
- `CompanyDirectory`: `currentPrintHeader()` (company data + logo + language for the printer).
- `settings/Company`, `CompanySettingsDto`: `documentLanguage`, `hasLogo`. `CompanyLogoService` (new) +
  `CompanySettingsController`: the 3 logo endpoints.

**Sales**
- `SalesDocument`: `companyTaxRegime` column. `SalesValidationService`: snapshot, proforma check, expired lots,
  credit-note amount. `SalesDraftService`: proforma check, proforma price passed to pricing, default depot, amount check
  at save. `SalesDto`: `depotId` optional (credit notes). `SalesCreditCheck`: BL + direct invoice only.
  `SalesPricing`: proforma prices honoured. `SalesQuantities`: `checkCreditAmount`. `SalesLotAssignment`:
  `requireNotExpired`. `SalesReadService`: TVA from the snapshot. `SalesConversions` (new): converted once.
  `SalesPrintModel` + `SalesPrintService` (new) + `SalesController`: `/pdf` and `/ticket`.

**Purchases** — `PurchasePrintService` (new) + `PurchaseController`: `/pdf` for orders.

**Docs** — `BLUEPRINT.md`: PDF row (Gotenberg version, module), company print settings, snapshot row, credit limit,
proforma prices honoured, proforma converted once, lots (expired), credit note depot and amount, accountant checklist
"check the legal mentions printed on invoices".

**Tests** — new: `AmountInWordsTests`, `GotenbergImageTests`, `GotenbergTestContainer`, `PdfDoc` (PDF reader helper),
`PrintingIntegrationTests`, `SalesFixesIntegrationTests`, `SalesTaxRegimeMigrationTests`; changed:
`TestcontainersConfiguration` (Gotenberg container), `ModularityTests`, `SalesControlsIntegrationTests`.

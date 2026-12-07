# 33 — English interface (third language) + English screenshots

Branch: `feature/english-ui` (from an up-to-date `main`). Not pushed, no pull request.

Scope: the **interface** only. Printed documents (PDF) and Excel exports stay French / Arabic / bilingual. French stays
the default language.

## What changed and why (file by file)

### Frontend
- `frontend/src/i18n/en.json` (new): every key of `fr.json` in short UI English, same keys, same `{{placeholders}}`,
  same plural forms (`audit.fieldsCount_one/_other`). The glossary of the prompt is used everywhere (Delivery note,
  Credit note, Customer payment / Supplier payment, Bill of exchange (traite), Stamp duty, VAT, excl. / incl. VAT,
  Avg. cost (CMUP), Depot, Cash box, Statement, Receivables / Payables, Inventory count, Packaging, Lot / expiry,
  Master data, Dashboard). NIF, NIS, RC, AI, IFU, CCP, RIB and DA are kept. `errors.*` are translated too.
- `fr.json`, `ar.json`: new `language.en` ("English"), and the new keys below (same keys in the three files).
- `i18n/index.ts`: `LANGUAGES = ['fr','ar','en']`, `isLanguage` accepts `en`, direction `ltr` for English, dayjs
  locale per language (`en-gb` for English, so the short date `L` stays DD/MM/YYYY), default still `fr`.
- `i18n/LocaleProvider.tsx`: antd locale per language (`en_GB` for English).
- Number / date formatting: nothing to change. `format/number.ts` never branches on the language (same `1 234,56 DA`
  everywhere; `money.DZD` is "DA" in en.json), `chartConfig.ts` and the dashboard only test `=== 'ar'`, so English
  already gets exactly what French gets (`fr-DZ` chart locale, LTR).
- `components/LanguageSwitch.tsx`: three options, Français / English / العربية (labels from the json files).
- `settings/UsersPage.tsx`: the user form's language list gets English (the backend accepts it now, see below).
- `i18n/i18n.test.tsx`: the "same keys" test covers the three files; new test "same `{{placeholders}}` in the three
  files" (a plural form may leave out `{{count}}`: Arabic writes "حقل واحد"); new test English →
  `<html lang="en" dir="ltr">`, dayjs `en-gb`, `09/03/2026`, localStorage; new test the switch order.
- Hard-coded French found in the click-through, moved to the json files:
  - **Permission descriptions** on the role screen came from the backend catalogue (FR / AR only). New section
    `permissionNames.*` in the three files (FR / AR copied word for word from `Permission.java`, EN written here);
    `settings/PermissionChecklist.tsx` reads them and falls back to the backend text for a future code.
  - **French typographic colon** " : " hard-coded in 14 places ("Opening balance : …", "Stamp duty : …", "Due date :
    …", error lines, chart tooltip, depot balances…). New key `common.colon` (FR / AR keep " : ", EN ": "), plus
    `documents.dueDateValue` and `stock.card.depotBalance`. Files: `AllocationTable`, `CashBoxesPage`,
    `PaymentEditorPage`, `StatementPage`, `PurchaseEditorPage`, `SalesEditorPage`, `CounterPage`,
    `TemporaryPasswordModal`, `StockCardPage`, `documentErrors.ts`, `errorMessage.ts`, `chartConfig.ts`.

### Backend
- `V24__english_interface.sql` (new): drops and re-adds `app_user_language_check` (the name PostgreSQL gave the
  unnamed CHECK of V1, checked in the dev database) with `('fr','ar','en')`. No old migration touched.
- `AuthController.java`: the two `@Pattern("fr|ar")` → `"fr|ar|en"`, comments updated.
- `UserDto.java`: same pattern for creating / editing a user (the users screen offers English now).
- `AuthRepository.java`, `ReportLabels.java`: comments only.

### Places in the backend that use a language (prompt item 8)
| Place | What arrives | With 'en' |
|---|---|---|
| `app_user.language` (V1 CHECK, `AuthController` login + `PUT me/language`, `UserDto`) | the interface language | accepted (V24 + patterns) |
| PDFs: `PrintLanguage.fromParam` (sales, purchases, payments, statements) | `?lang=fr\|ar\|bilingual`, none = company default (`company.document_language`, FR/AR/BILINGUAL) | the SPA never sends the interface language here (the print menu only offers FR / AR / bilingual). Without `lang` the company default applies → French. `?lang=en` is refused (400) like any unknown value: there is no English print |
| Excel exports: `ReportLabels.isArabic` / `get` (`ReportExports`, `AccountingExports`) | the SPA sends `?lang=<interface language>` | anything but `ar` → French headers, LTR sheet. No change needed; now tested |
| CLI (`onboard-tenant`, `update-tenant`, `list-tenants`) | nothing: the owner is created with the column default `fr` | not concerned |
| Import templates, audit, error messages | no language (the SPA translates the error codes) | not concerned |

## Tests and checks
| Check | Result |
|---|---|
| `npm test` (Vitest) | **29 files, 290 tests passed** |
| `npm run lint` (oxlint, in `node:26.13.0-trixie-slim`: the Windows binary is blocked on this PC) | **0 warnings, 0 errors** (178 files) |
| `npm run build` (tsc -b + Vite) | **OK** |
| `.\mvnw test` (full) | **460 tests, 0 failures, 0 errors, 3 skipped** (the 3 skips are older), BUILD SUCCESS |

New / changed backend tests:
- `PrintingIntegrationTests.englishUserGetsEnFromMeAndPrintsInFrench`: a user saves `en`, logs in again, `/me` says
  `en`, the invoice printed with the default language is French (FACTURE, no Arabic), `?lang=en` → 400, `de` → 400.
- `ReportsIntegrationTests`: sales Excel and VAT Excel with `lang=en` → French headers, not RTL.
- `AccountIntegrationTests`: the two old tests asserted that `en` is **refused**; they now assert it is accepted
  and use `de` as the refused value.

The first full run had 2 failures, then 1 (those old assertions, then one wrong expectation of mine); fixed, the
third full run is green.

## Screenshots
- `tools/screenshots/shoot.mjs`: `--lang fr|en|ar` (env `SHOOT_LANG`, default `en`). Shots are named `-<lang>`; the
  dashboard is also taken in the two other languages through the app's switch. The texts it looks for (search
  placeholder, depot dialog, scan field, switch labels) now come from the app's own json files, not hard-coded
  French. It ends by switching the account back to French (the login saves the login page's language).
- Taken with `--lang en` (Vivaldi, demo owner 0550000030, password given in chat, passed only through an env
  variable; checked: it is in no file): `dashboard-en`, `invoice-en`, `products-en`, `statement-en`, `counter-en`,
  plus `dashboard-fr` and `dashboard-ar` retaken (the switch has three options now). Old `invoice-fr`, `products-fr`,
  `statement-fr`, `counter-fr` deleted. I opened every PNG: English everywhere (except data), data loaded, nothing
  cut; the shots were retaken after the colon fix.
- `README.md`: "in English, French and Arabic (right to left)"; grid = English shots + a row "Dashboard in French |
  Dashboard in Arabic"; "What it does" says printed documents and accountant exports stay French / Arabic /
  bilingual; repository map updated.

Stack used: the backend already running on :8080 (a `spring-boot:run` from this repo, started before this session;
its devtools restarted it on the new classes and Flyway applied V24 to the dev database) and a Vite dev server I
started on :5175 (5173 / 5174 were taken by other dev servers). I did not stop processes I had not started.

## Click-through in English
A throwaway read-only script (scratchpad, not committed) logged in in English and visited the 49 menu routes, the first
document of every document list, the new-document forms, the drawers (and their tabs) of products, customers,
suppliers, users, roles, depots, accounts, and the date picker; it printed every line with a French UI word.
Found and fixed: the permission descriptions and the " : " separators (above). Everything else in French on screen is
**data**, not interface: product / family / customer / supplier / depot / account names, seeded reference data
(units "PCS", price levels "Gros / Demi-gros / Détail", "Client comptoir", "Caisse principale"), and the names of
the predefined roles ("Propriétaire", "Gérant", "Caissier"…), which are stored in the `role` table (they show in
French in Arabic too).

## Noticed, not fixed
1. **Payments lists show `null payments.instrumentStatus.null`** for cash / transfer / card payments (customer and
   supplier payments lists, in every language). `PaymentListPage.tsx` tests `!== undefined` but the API sends
   `null`. Pre-existing (not caused by this prompt).
2. Predefined role names and seeded master data (price levels Gros / Demi-gros / Détail, units, counter customer) are
   French data: an English user sees them in French. Translating them would need a decision (e.g. translate by
   `system_code` in the UI).
3. The document detail footer shows "Validated on <today>" for demo documents dated months ago: the seed validates
   them all today (seed behaviour, not a UI bug).
4. `shoot.mjs` cannot put back the account's previous language (the login itself overwrites it), so it ends in
   French, as before.
5. The English texts were written without a native-speaker review; worth a read by the developer.

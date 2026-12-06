# 14 — Master data, settings and import screens (frontend)

Status: **all checks green → committed on `feature/masterdata-frontend`, merged `--no-ff` into `main`, branch deleted.**
(Commit `6e5459e` "Add master data, settings and import screens", merge `170fdbc`.)

**One thing from the prompt is NOT done:** the product list has no "prix niveau par défaut" column — the API's
product *list item* has no price (only the detail / price grid have). See "Not done / differences" (1).

## Results in one table

| Check | Result |
|---|---|
| `npm run lint` (oxlint) | 0 warnings, 0 errors |
| `tsc -b` (part of the build) | no error |
| `npm test` (vitest) | **16 files, 126 tests passed** (21 before + 105 new); run 3 times in a row, same result |
| `npm run build` | OK, **no big-bundle warning** (largest chunk 435 kB, limit 500 kB); every screen is its own lazy chunk, the import wizard is a separate 37 kB chunk loaded on first click |
| Backend `.\mvnw test` | **80 tests, 0 failures, BUILD SUCCESS** (nothing changed in the backend) |
| Backend + `npm run dev`, curl through `http://localhost:5173` (demo account) | all the calls the screens use answered as expected (section 5); both servers stopped, ports 5173 and 8080 free |

No dependency added (no new package in `package.json`). No backend change.

## 1. The screens (menu "Données de base" and "Paramètres" are folders with sub-entries)

| Menu → screen | URL | Permission | What it does |
|---|---|---|---|
| Données de base → **Produits** | `/app/masterdata/products` | view (edit to change) | List: code, désignation (FR or AR by language, French if no Arabic name), famille, unité, TVA, actif. Search (code / names / barcode / packaging barcode), family filter (tree select), status filter, paging, sort (code, désignation). Side form with 3 tabs: **Général** (all fields; cost price read-only only if the API returns it), **Conditionnements** (inline add / edit / archive), **Prix** (grid). **Importer** button |
| → **Familles** | `/app/masterdata/families` | view / edit | Tree (expanded), status filter, click = edit, "+ Sous-famille", archive / unarchive; form = name + parent (a family and its sub-families are not offered as its own parent) |
| → **Clients** | `/app/masterdata/customers` | view / edit | List: code, nom, téléphone, wilaya, niveau de prix, plafond (shows "Sans limite" when empty), actif; filters wilaya + niveau; **Importer**. Form: identity, contact, fiscal ids, régime fiscal, exonéré TVA, niveau (placeholder = "Niveau par défaut (Gros)"), plafond (empty = sans limite), délai de paiement, notes. COMPTOIR: no archive button, code read-only |
| → **Fournisseurs** | `/app/masterdata/suppliers` | view / edit | Same screen without the sales terms. **Importer** |
| → **Référentiels** | `/app/masterdata/reference-data` | view / edit | 3 tabs: TVA (code, nom, taux), Unités (code, FR, AR), Niveaux de prix (nom, ordre, par défaut; the default level's archive button is disabled with the reason, its switch can't be turned off) |
| Paramètres → **Société** | `/app/settings/company` | platform.settings.edit | One form: legal identity, RC / NIF / NIS / AI, RIB + bank, tax regime; currency shown, read-only |
| → **Dépôts** | `/app/settings/depots` | platform.settings.edit | List + side form; archiving the last active depot shows the `LAST_ACTIVE_DEPOT` message |
| → **Droit de timbre** | `/app/settings/stamp-duty` | platform.settings.edit | Brackets table + side form (date, from, to, rate, minimum), amounts as "300,00 DA", visible note "Barème de la Loi de Finances en vigueur, à faire valider par votre comptable." (also in the form) |

**Menu rule**: an area (`Données de base`, `Paramètres`) shows as a folder with the sub-entries the user has the exact permission
for (`masterdata.view`, `platform.settings.edit`). An area the user can see by prefix but with no sub-entry (e.g. only
`platform.users.manage`) stays a plain link to the "à venir" page — I kept the old area rule so the old menu tests stay green.
Typing a URL without the permission shows "Accès refusé" (`RequirePermission`); `/app/masterdata` and `/app/settings` open on
the first screen the user may see.

**Import wizard** (Produits, Clients, Fournisseurs; only with masterdata.edit): modal, 3 steps.
1. Warning "supprimez la ligne d'exemple avant d'importer" + template link (plain download link, the cookie does the auth), file picker (.xlsx / .csv; other extension or > 10 MB refused before sending), option *si le code existe : signaler une erreur / mettre à jour* (with a sentence saying only filled cells change the record).
2. Preview (nothing written): counts à créer / à mettre à jour / lignes en erreur, new families, error table (ligne, colonne, message from the code + params), notice when `errorsTruncated`. **Import button disabled while `errorCount > 0`** (or 0 rows).
3. Commit, then summary (créés / mis à jour / familles créées); lists and families refresh. If the data changed between preview and commit (`IMPORT_HAS_ERRORS` with `details.report`) the fresh errors replace the preview.

## 2. Part 1 — the small items from report 12

| Item | Done |
|---|---|
| Go back to the first asked URL after login | `RequireSession` redirects to `/login` with router state `{from}`; `LoginPage` navigates to it; the 401 handler (session expired) remembers the current page too; the company picker keeps it when there is no company yet. Only paths inside `/app` are accepted (`//evil.com`, `https://…`, `/login` are ignored) — `auth/returnTo.ts` |
| "Serveur indisponible, réessayez dans un instant" | `NETWORK_ERROR` and `HTTP_ERROR` with 502 / 503 / 504 → `errors.SERVER_UNAVAILABLE` (FR + AR); `errors.NETWORK_ERROR` has the same text. Checked live: with the backend stopped, the Vite proxy answers `502 Bad Gateway` (text/plain) — so the case really happens in dev. A plain 500 stays "erreur inattendue" |
| Login language in the body | `login(login, password, language)`; the language is the one shown on the login page |

## 3. The reusable blocks (and how a new module uses them)

| File | What it is |
|---|---|
| `crud/listQuery.ts` | `buildListQuery(state)`: `q`, `status`, extra filters, `page` (0-based), `size`, `sort=field[,desc]` — same rules as report 13. `Page<T>` type |
| `crud/createCrud.ts` | `createCrud<List, Detail, Request>({key, basePath})`: `fetchList`, `create`, `update`, `archive`, `unarchive`, `useDetail(id)`, `useAllRows()` (drop-downs), `useArchiveActions()`. Cache keys `[...key,'list'|'detail'|'options',…]`; every change invalidates the whole `key` |
| `crud/ListPage.tsx` | The list screen: debounced search, Actifs / Archivés / Tous, antd Table with server paging + sorting, "Nouveau" (only with the edit permission), row click, archive / unarchive with a confirmation and the translated reason if refused. Props: `columns`, `fetchList`, `filters` + `filtersNode` (extra filters), `toolbarExtra`, `archive`, `paged={false}` for small lists |
| `crud/activeColumn.tsx` | The Actif / Archivé tag column |
| `crud/useDrawerSelection.ts` | What the side form shows (closed / new / row *id*), loads the row's detail fresh at every opening |
| `crud/EntityDrawer.tsx` | Drawer + Form: create / edit, read-only mode, skeleton while loading, **"unsaved changes" confirmation** on every way of closing, server errors shown where they belong, opens on the end side (left in Arabic), optional extra tabs, `extraDirty` for unsaved work in a tab |
| `crud/formErrors.ts` | Server error → field: `VALIDATION_ERROR` (`details.fields`) → each field; `DUPLICATE_CODE` → `code`; `DUPLICATE_BARCODE` → `barcode`; `DUPLICATE_NAME` → `name` (or another field with `fieldMap`); `INVALID_REFERENCE` → the field it names; **anything else → an alert with `errorMessage()`** |
| `crud/rules.ts` | Form rules matching the backend limits (`LIMITS`, `required`, `maxLength`, `email`, `decimalRule`) |
| `format/number.ts` | `formatAmount` (always 2 decimals) · `formatPrice` (2 to 4, useless zeros cut) · `formatQuantity` (0 to 3) · `formatRate` · `formatMoney` → `1 234,56 DA` (`دج` in Arabic), Latin digits in both languages, non-breaking space as the group separator; `parseDecimal` accepts `,` and `.`, spaces, Arabic-Indic digits; half-up rounding on the digits as written |
| `components/DecimalInput.tsx` | The input for amounts / prices / quantities: keeps what you type, gives the form a number (`null` empty, `NaN` invalid → the rule says "Saisissez un nombre") |
| `api/client.ts` → `api.upload` | multipart POST (browser sets the Content-Type), CSRF as usual |
| `masterdata/import/ImportWizard.tsx` (+ `ImportButton`, `rowErrorText`) | The 3-step import for any `ImportType` |

**Adding a new master-data entity, e.g. "Marques" (≈ 60 lines, the same as `ReferenceDataPage.tsx`'s tabs):**
```tsx
// 1. api.ts
export const brands = createCrud<Brand, Brand, BrandRequest>({ key: ['masterdata', 'brands'], basePath: '/masterdata/brands' })
// 2. BrandsPage.tsx
const drawer = useDrawerSelection(brands)
const archive = brands.useArchiveActions()
<ListPage<Brand> queryKey={brands.key} fetchList={brands.fetchList} editPermission="masterdata.edit"
   columns={[{ key: 'name', title: t('fields.name'), dataIndex: 'name', sorter: true }, activeColumn(t)]}
   onNew={drawer.openNew} onOpen={(row) => drawer.openEdit(row.id)} archive={archive} rowLabel={(r) => r.name} />
<EntityDrawer<BrandForm, Brand> open={drawer.open} onClose={drawer.close} formKey={drawer.formKey}
   title={...} loading={drawer.loading} loadError={drawer.loadError} initialValues={drawer.detail ?? {}}
   save={(v) => drawer.detail ? brands.update(drawer.detail.id, v) : brands.create(v)}
   onSaved={() => { void archive.refresh(); drawer.close() }}>
  {() => <Form.Item name="name" label={t('fields.name')} rules={[required(t), maxLength(t, LIMITS.NAME)]}><Input /></Form.Item>}
</EntityDrawer>
// 3. router.tsx: one lazy line;  layout/menu.ts: one entry;  fr.json + ar.json: the texts
```
Form field names = the names of the API request, so server field errors land on the right field. Rules: form values that the
form edits go in `initialValues`; money / quantity inputs use `DecimalInput` + `decimalRule`; display with `formatMoney` etc.
For a paged list, `fetchList` returns a `Page`; for a small list pass `paged={false}` and return an array.
In tests: `renderScreen()` and `fakeBackend()` from `src/test/render.tsx`.

## 4. Tests (126 total; the 21 old ones are unchanged and green)

| File | Tests | Proves |
|---|---|---|
| `crud/listQuery.test.ts` | 6 | query string: defaults, `q` trimmed, status, page 0-based, size, `sort=field,desc`, extra filters (empty ones left out), small lists send no page / sort, special characters encoded |
| `crud/ListPage.test.tsx` | 12 | first request `status=active&page=0&size=50`; **search debounced** (3 keys = 1 request) and sent as `q`; status filter; page 2 → `page=1`; a new filter goes back to `page=0`; sort cycle `code` → `code,desc` → none; extra filters; "Nouveau" / archive only with the edit permission; row click; archive confirmation → `archive(id)` without opening the row; unarchive; refused archive shows the translated reason; **RTL** (Arabic texts, antd rtl classes, `dir="rtl"`) |
| `crud/EntityDrawer.test.tsx` | 9 | closes at once if unmodified; **"unsaved changes" confirm** (keep editing / discard); client validation blocks the save; values sent and `onSaved`; **`DUPLICATE_CODE` under the Code field**; `VALIDATION_ERROR` under the named field; other errors as an alert (translated); read-only has no Save; **RTL: drawer on the left**, Arabic buttons |
| `crud/formErrors.test.ts` | 8 | the mapping rules above, incl. `fieldMap`, `INVALID_REFERENCE`, `IN_USE` text with what uses it |
| `masterdata/PricesTab.test.tsx` | 10 | effective price = base × qty (rounded 4); price problems; **edit disabled without the prices permission** (inputs disabled, no Save); **hint `= 426,00`** in an empty packaging cell and it follows the typed base price; Save sends exactly the cells with a price (PUT body); wrong price blocks Save; reset; `.` accepted |
| `masterdata/import/ImportWizard.test.tsx` | 10 | step 1 warning + template link + file needed; bad extension refused before sending; **preview with errors → table with translated messages, import button disabled and no commit request**; truncated notice; **0 errors → commit → success summary**, lists + families refreshed; `onExisting=update`; file error (MISSING_COLUMN); `IMPORT_HAS_ERRORS` at commit shows the fresh report; every row-error code has FR and AR text |
| `masterdata/screens.test.tsx` | 18 | Products: list, open → values; cost price only when returned; designation follows the language; **duplicate barcode shows under the barcode field**; new product (tabs wait for the first save); tabs show packagings and the grid; read-only user; Importer button only with edit. Customers: credit limit shown / "Sans limite", Archiver hidden for COMPTOIR only, COMPTOIR code read-only, empty limit sent as `null`, `150 000,5` read and sent as 150000.5. Default price level can't be archived; stamp duty note + amounts; `LAST_ACTIVE_DEPOT`; families tree + "+ Sous-famille" + `FAMILY_CYCLE`; company form (currency read-only, not sent) |
| `layout/menuEntries.test.ts` | 7 | sub-entries by permission (masterdata.view → 5 screens; edit alone → none; platform.settings.edit → 3; users-only keeps the area without screens), paths, selected entry from the URL |
| `App.masterdata.test.tsx` | 3 | whole app with a fake backend: **anonymous opens `/app/masterdata/products` → login (language sent) → lands on the products page**, menu has the sub-entries; no permission → "Accès refusé" and no menu entry; `/app/masterdata` opens on Produits |
| `format/number.test.ts` | 11 | amounts / prices / quantities / rates, `1 234,56 DA` and `دج` with Latin digits, negative zero, floating-point noise, parsing `,` `.` spaces Arabic digits, NaN, half-up rounding |
| `api/client.extras.test.ts` | 8 | multipart (no JSON Content-Type, CSRF header); login body has `language`; 502 / 503 / 504 and no network → "Serveur indisponible" (FR + AR); other errors are not |
| `auth/returnTo.test.ts` | 3 | safe paths only |

Notes on the tests: antd is slow in jsdom. One run failed because the first test of a file took just over Vitest's 5 s default
(all files run in parallel); I raised `testTimeout` to 30 s (`vite.config.ts`) and testing-library's `asyncUtilTimeout` to 5 s
(`test/setup.ts`), then ran the suite 3 times: green each time. I also added a `ResizeObserver` stub to `test/setup.ts` (jsdom
doesn't have it; antd's Table needs it). Run Maven and Vitest one after the other, not together.

## 5. Live check (dev database, demo account, through the Vite proxy)

Backend started (`Started BackendApplication in 9.3 s`), `npm run dev`. With curl, all via `http://localhost:5173`:

| Call | Answer |
|---|---|
| `GET /app/masterdata/products` | 200 `text/html` (the SPA) |
| csrf → `POST /api/auth/login` with `"language":"fr"` | 200, "Propriétaire Démo", "Démo Grossiste SARL", 35 permissions |
| tax-rates, units, price-levels (`status=all`) | 200: 3 TVA (Exonéré, 19 %, 9 %), 4 units (KG, L, M, PCS), 3 levels (Gros, Demi-gros, Détail) |
| families tree / families | 200, empty |
| products (list, with `q`, `sort=nameFr,desc`) | 200 pages, 0 items |
| customers / suppliers | 200: 1 customer (COMPTOIR), 0 suppliers |
| `/settings/company`, `/settings/depots`, `/settings/stamp-duty-brackets` | 200 (company data, depot "Dépôt principal", no bracket) |
| template `products.xlsx` | 200, xlsx, 3949 bytes |
| **multipart preview of the template itself** | 200 `{toCreate:1, errorCount:0, newFamilies:["Boissons"]}` — confirms the "delete the example row" warning is needed |
| commit of a CSV with bad rows | 400 `IMPORT_HAS_ERRORS` with `details.report` (what the wizard reads) |
| product with blank code | 400 `VALIDATION_ERROR` `details.fields {code, nameFr}` |
| customer with code COMPTOIR | 409 `DUPLICATE_CODE` `details.field "code"` |
| archive the only depot / the default price level | 409 `LAST_ACTIVE_DEPOT` / 409 `CANNOT_ARCHIVE_DEFAULT` |
| backend stopped, `GET /api/auth/me` through Vite | **502 Bad Gateway, text/plain** |

No data was created (every write above was a preview or a refused request; products still 0). The only change in the
dev database is the demo user's last-login time (I logged in). Both servers were stopped by port (as in earlier reports,
the forked java / node outlive their parent command); 5173 and 8080 are free.

**I could not click through the screens in a real browser from here.** They are checked by 126 jsdom tests, the build and the
curl checks above — not by eye. Please try them once in FR and AR (section 7).

## 6. Not done / differences from the prompt

1. **Product list: no "prix niveau par défaut" column.** `GET /products` returns no price (list item = code, names, family,
   unit, TVA, active, costPrice). The only ways to show it would be one extra request per row (50 per page) or a backend
   change. Suggested fix: add `defaultPriceHt` (price of the default level, base unit) to `ProductDto.ListItem`; then it is
   one column in `ProductsPage.tsx`.
2. **Wilaya** is free text in the database; the 58 wilayas are only *suggestions* (list in `masterdata/wilayas.ts`, French
   spellings). The list filter compares the text ignoring case, so a customer imported as "ALGER" matches the filter "Alger"
   but "Alger-Centre" doesn't.
3. The customers list item has no `counterCustomer` flag, so the list hides Archiver by the code `COMPTOIR` (the backend
   guarantees that code is protected and locked). The form uses the real flag from the detail.
4. The Arabic text is mine: **please have a native speaker review `ar.json`** (new parts: fields, validation, import errors,
   menu entries, stamp duty). Arabic currency is written `دج`, French `DA`.

## 7. Try it in the browser

```
docker compose up -d                       # repo root
.\mvnw spring-boot:run                     # backend\   (terminal 1)
npm install; npm run dev                   # frontend\  (terminal 2)  -> http://localhost:5173
```
Login: phone **0550000001** (the demo owner; password in report 12).

1. Open **http://localhost:5173/app/masterdata/products** while logged out → login → you land on the products page, not the dashboard.
2. Menu: "Données de base" is open with Produits / Familles / Clients / Fournisseurs / Référentiels; "Paramètres" has Société / Dépôts / Droit de timbre.
3. **Référentiels** → Niveaux de prix: Gros has the "Par défaut" tag and a disabled Archiver. Try to create a unit with an existing code → the error shows under the field.
4. **Familles** → "Nouvelle famille" "Épicerie", then "+ Sous-famille" on it → "Pâtes". Try archiving Épicerie → IN_USE message.
5. **Produits** → Nouveau: code `RIZ5`, FR name, unit, TVA → Enregistrer: the form stays open in edit mode. Tab **Conditionnements**: add "Carton" = 12. Tab **Prix**: type `35,5` for Gros / base unit → the Carton cell shows `= 426,00` as a hint; Enregistrer les prix. Change a field and press Annuler → "unsaved changes" question.
6. **Importer** (Produits): download the template, **delete the example row**, add 2–3 products (one with an error, e.g. empty Code) → preview shows the error table and the Importer button is disabled; fix it → preview OK → Importer → summary; the list shows the new products.
7. **Clients**: COMPTOIR has no Archiver and its code is read-only; create a customer with the credit limit empty ("Sans limite") and then `150 000,5`.
8. **Paramètres** → Société: fill RC / NIF / RIB, Enregistrer. Dépôts: archive the only depot → message. Droit de timbre: add `0 → 300` at 1 % min 5, and `300 → sans limite`; look at the Loi de Finances note.
9. Switch to **العربية** (header): everything flips right-to-left, the side form opens on the left, numbers stay `1 234,56`.
10. Stop the backend and reload: "Serveur indisponible, réessayez dans un instant".

Tests: `npm test`, `npm run test:watch`, `npm run lint`, `npm run build`.

## 8. Things noticed but NOT fixed

1. **Sort vs displayed name in Arabic**: the designation column sorts by `nameAr` in Arabic, but shows the French name for a product with no Arabic name; such rows sort together at one end.
2. **Price grid = whole grid**: the PUT replaces all cells, so if two users edit the same product's prices, the last save wins (no version check in the API).
3. The families tree has no search (its endpoint has no `q`); with the filter *Archivés* the tree shows what the API returns for `status=archived` (not checked with archived children under active parents).
4. **File input** is a plain `<input type="file">` (not antd's Upload): simpler and testable; no drag-and-drop. The backend also accepts `.txt` CSV; the wizard accepts only `.xlsx` / `.csv`.
5. The template link is a plain download link: if the session had expired, the browser would save the JSON error instead of the xlsx.
6. `GET /api/settings/company` needs `platform.settings.edit` (report 13 point 9): a Gérant sees no Paramètres at all. BLUEPRINT item added as asked.
7. Closing the import wizard during the commit isn't blocked (the commit finishes on the server anyway; all or nothing).
8. After a failed save on the product form, the tab switches back to "Général" (where the fields are); an error on a packaging row stays on its own tab.
9. The `Rapports` entry and menu icons are still missing (as in report 12).
10. `frontend/README.md` is still the Vite template text. Python rewrote some existing files with Windows line endings: Git normalizes them (warnings only).
11. In the tests the antd confirm dialogs show their title twice in the DOM (I did not investigate why; probably a copy kept for the animation), so a few tests use `findAllByText` / `.at(-1)`. Users see one dialog.
12. A product's price grid and packagings are separate requests from the product's General save: leaving the page after changing only a packaging is fine (saved at once), but there is no "undo".

## 9. In simple words

**Why one `ListPage` and one `EntityDrawer`.** Every master-data screen is the same story: a table you can search, filter, sort
and page on the server; a button "Nouveau"; click a row to edit it in a side panel; archive instead of delete. Writing that
nine times would mean nine copies of the same bugs. So the story is written once. A screen only says *what* is different: its
columns, its fields, and which API address to use. When you add "Marques" next month it is ~60 lines, and it already has the
confirmation before closing, the field errors, the Arabic layout and the permission checks.

**How server errors reach the right field.** The backend answers an error as `{code, details}`. For `VALIDATION_ERROR` the
details name the fields; for `DUPLICATE_CODE` we know it is the `code` field. `formErrors.ts` turns that into "put this text
under this field". Because every form field has the same name as in the API request (`barcode`, `familyId`…), no table of
exceptions is needed. Errors that belong to no field (a depot that can't be archived) become a red alert instead.

**Why `DecimalInput` keeps its own text.** If the input stored the number directly, typing `12,` would turn into `12` and you could
never type the comma. So the input keeps the *text* you type and tells the form the *number* it means. In Algeria people type
`,` or `.` equally, so both work, and so do spaces (`1 234`).

**Why tests use `fakeBackend`.** A test should not need a database. `fakeBackend` replaces the browser's `fetch` with a small
function that answers like the real API (we checked the real shapes with curl in section 5), so the whole screen — table,
drawer, validation, requests sent — runs for real, in a simulated browser, in milliseconds.

## 10. Files changed, in simple words

**Frontend, new** (`frontend/src`)
- `crud/` — the reusable blocks: `listQuery.ts`, `createCrud.ts`, `ListPage.tsx`, `activeColumn.tsx`, `useDrawerSelection.ts`, `EntityDrawer.tsx`, `formErrors.ts`, `rules.ts`, `useDebouncedValue.ts` (+ tests).
- `format/number.ts` — numbers / money / quantities (show and read); `components/DecimalInput.tsx` — the number input.
- `masterdata/` — `types.ts` (API shapes), `api.ts` (all the calls), `options.ts` (drop-downs), `wilayas.ts`, `ProductsPage`, `PackagingsTab`, `PricesTab` + `priceGrid.ts` (grid logic), `FamiliesPage`, `PartnersPage` + `PartnerFormFields` (+ `CustomersPage`, `SuppliersPage`), `ReferenceDataPage`, `import/` (`ImportButton`, `ImportWizard`, `rowErrorText`).
- `settings/` — `CompanyPage`, `DepotsPage`, `StampDutyPage`.
- `auth/RequirePermission.tsx` (route guard by permission), `auth/returnTo.ts` (go back to the first asked page).
- `test/render.tsx` — `renderScreen` and `fakeBackend` for tests.

**Frontend, changed**
- `api/client.ts` (`api.upload`), `api/auth.ts` + `auth/actions.ts` (language in the login body), `i18n/errorMessage.ts` (server unavailable, `usedBy` text), `i18n/fr.json` + `ar.json` (≈ 300 new keys each, same keys in both, checked by the existing test).
- `layout/menu.ts` (sub-entries), `layout/AppLayout.tsx` (menu folders), `router.tsx` (new lazy routes + permission guards), `pages/AreaPlaceholderPage.tsx` (opens an area on its first screen).
- `auth/RequireSession.tsx`, `auth/RequireCompany.tsx`, `pages/LoginPage.tsx`, `pages/SelectCompanyPage.tsx`, `main.tsx` (return to the asked page).
- `index.css` (faded archived rows), `test/setup.ts` + `vite.config.ts` (jsdom stubs, test timeouts).

**Docs**: `BLUEPRINT.md` — three unticked items added under "Pending hardening" (import performance, audit_log rows, settings view permission).

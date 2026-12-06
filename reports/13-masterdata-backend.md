# 13 — Master data APIs, settings, Excel/CSV import (+ small auth items)

Status: **all checks green → committed on `feature/masterdata-backend`, merged `--no-ff` into `main`, branch deleted.**
(Commit `3b91d93` "Add master data APIs, settings and Excel/CSV import", merge `9a82f0f`.)

## Results in one table

| Check | Result |
|---|---|
| `.\mvnw -q compile` | exit 0 |
| `.\mvnw test` | **Tests run: 80, Failures: 0, Errors: 0 — BUILD SUCCESS** (51 before + 29 new) |
| App start on the dev database | `Schema "public" is up to date`, `Started BackendApplication in 14.6 s`; stopped afterwards (port 8080 free) |
| curl on the running app (demo account) | login 200; price levels Gros (default) / Demi-gros / Détail; products page `{"items":[],"totalItems":0,...}`; template download 200 (xlsx, 3950 bytes); depots `PRIN`; unknown product → 404 `NOT_FOUND` |

No migration was added (the tables, constraints and grants from V2–V12 were enough).

### Dependencies added (`backend/pom.xml`)

| Dependency | Version | Why |
|---|---|---|
| `org.apache.poi:poi-ooxml` | **5.5.1** (Nov 2025) | read and write `.xlsx`. I did not take 6.0.0: it is a new major version released 3 weeks ago |
| `org.apache.commons:commons-csv` | **1.14.1** | read CSV (quotes, separators) |

Spring Boot does not manage these versions, so they are properties in the pom (`poi.version`, `commons-csv.version`).

## PART 1 — small items from report 12

| Item | What I did |
|---|---|
| `build/` in `.gitignore` | added (root `.gitignore`) |
| login `language` | `POST /api/auth/login` accepts an optional `"language": "fr"\|"ar"` (other values → 400 `VALIDATION_ERROR`). After a **successful** login it is saved on the user, so the login-page choice wins. The SQL only writes when the value really changes (no needless `updated_at` at every login) |
| change-password, wrong current password | counted with `auth_record_login_result(user, false)`, in its own transaction (so it stays counted even though the request fails). Answer: 400 `CURRENT_PASSWORD_INVALID`. If **this** failure locks the account (5th in a row), **all** the user's sessions are deleted (this one too, its cookie is expired) and the answer is **423 `ACCOUNT_LOCKED`** + `lockedUntil` |
| change-password, success | the other sessions are ended (as before), then this session gets a **new id** (`request.changeSessionId()`). Order matters: other sessions are ended first, while the database still has this session's old id |
| CLAUDE.md section 3 | new point 4: `npm test`, `npm run test:watch`, `npm run lint` (and `.\mvnw test` needs Docker) |
| tests | 3 new in `AccountIntegrationTests` (see PART 3) |

New small class `platform.auth.AccountLockedException` (the 423), so the controller can recognise it and invalidate the
session before answering. Login uses it too (same JSON as before).

## PART 2 — endpoints

All JSON, all under `/api`, all need a logged-in user **with a current company**. Errors are
`{"code","message","details"}`. "list" = not paged (small tables), "page" = paged + sorted.

### Master data (`masterdata` module)

| Method | Path | Permission |
|---|---|---|
| GET | `/api/masterdata/tax-rates?status=&q=` (list) | masterdata.view |
| GET | `/api/masterdata/tax-rates/{id}` | masterdata.view |
| POST | `/api/masterdata/tax-rates` → 201 | masterdata.edit |
| PUT | `/api/masterdata/tax-rates/{id}` | masterdata.edit |
| POST | `/api/masterdata/tax-rates/{id}/archive` · `/unarchive` | masterdata.edit |
| GET/POST/PUT + archive/unarchive | `/api/masterdata/units...` (same shape) | view / edit |
| GET/POST/PUT + archive/unarchive | `/api/masterdata/families...` (same shape) | view / edit |
| GET | `/api/masterdata/families/tree?status=` | masterdata.view |
| GET/POST/PUT + archive/unarchive | `/api/masterdata/price-levels...` (same shape) | view / edit |
| GET | `/api/masterdata/products?q=&status=&familyId=&page=&size=&sort=` (page) | masterdata.view |
| GET | `/api/masterdata/products/lookup?q=&priceLevelId=` | masterdata.view |
| GET | `/api/masterdata/products/{id}` | masterdata.view |
| POST | `/api/masterdata/products` → 201 | masterdata.edit |
| PUT | `/api/masterdata/products/{id}` | masterdata.edit |
| POST | `/api/masterdata/products/{id}/archive` · `/unarchive` | masterdata.edit |
| POST | `/api/masterdata/products/{id}/packagings` → 201 | masterdata.edit |
| PUT | `/api/masterdata/products/{id}/packagings/{packagingId}` | masterdata.edit |
| POST | `/api/masterdata/products/{id}/packagings/{packagingId}/archive` · `/unarchive` | masterdata.edit |
| GET | `/api/masterdata/products/{id}/prices` | masterdata.view |
| PUT | `/api/masterdata/products/{id}/prices` | **masterdata.prices.edit** |
| GET | `/api/masterdata/customers?q=&status=&wilaya=&priceLevelId=&page=&size=&sort=` (page) | masterdata.view |
| GET/POST/PUT + archive/unarchive | `/api/masterdata/customers/{id}...` | view / edit |
| GET | `/api/masterdata/suppliers?q=&status=&wilaya=&page=&size=&sort=` (page) | masterdata.view |
| GET/POST/PUT + archive/unarchive | `/api/masterdata/suppliers/{id}...` | view / edit |
| GET | `/api/masterdata/import/templates/{products\|customers\|suppliers}.xlsx` | masterdata.edit |
| POST | `/api/masterdata/import/{type}?mode=preview\|commit&onExisting=error\|update` (multipart `file`) | masterdata.edit (+ masterdata.prices.edit for price cells) |

`masterdata.cost.view` is not an endpoint: it decides whether `costPrice` appears in product responses.

### Settings

| Method | Path | Permission | Module |
|---|---|---|---|
| GET / PUT | `/api/settings/company` | platform.settings.edit | platform (`platform.settings`) |
| GET (list) / GET `{id}` / POST / PUT / archive / unarchive | `/api/settings/depots...` | platform.settings.edit | platform |
| GET (list) / GET `{id}` / POST / PUT / archive / unarchive | `/api/settings/stamp-duty-brackets...` | platform.settings.edit | **sales** (`sales.stampduty`, the table is in V4__sales.sql) |

### Common rules (the pattern later modules copy)

- **Query parameters**: `status=active` (default, archived rows hidden) `| archived | all`; `q` = search text;
  `page` (0-based), `size` (default 50, max 200), `sort=field` or `sort=field,desc` — only listed fields, else 400.
  Product sort: `code` (default), `nameFr`, `nameAr`, `barcode`, `createdAt`, `updatedAt`. Customers / suppliers:
  `code`, `name`, `wilaya`, `createdAt`, `updatedAt`.
- **Search**: products: code, name FR, name AR, barcode, **and packaging barcodes**; customers / suppliers: code, name,
  phone, phone 2. `%` and `_` typed by the user are searched literally (escaped). `familyId` includes sub-families.
- **Page answer**: `{"items": [...], "page": 0, "size": 50, "totalItems": 123, "totalPages": 3}`. Lists use a small
  *list item*, `GET /{id}` a full *detail*.
- **PUT = the whole row** (a field left out is cleared). Texts are trimmed, empty = null.
- **Archive, never delete**: no DELETE endpoint in master data or settings. Archive/unarchive answer the row.
- **Error codes**: `NOT_FOUND` 404 (also another company's / tenant's row), `VALIDATION_ERROR` 400
  (`details.fields`), `INVALID_REFERENCE` 400 (an id in the body that is unknown, of another company, or archived),
  `DUPLICATE_CODE` / `DUPLICATE_NAME` / `DUPLICATE_BARCODE` 409, `IN_USE` 409 (`details.usedBy: {"products": 3}`),
  `CANNOT_ARCHIVE_DEFAULT` 409, `DEFAULT_LEVEL_REQUIRED` 400, `LEVEL_ARCHIVED` 400, `FAMILY_CYCLE` 400,
  `PARENT_ARCHIVED` 409, `COUNTER_CUSTOMER_PROTECTED` 409, `COUNTER_CUSTOMER_CODE_LOCKED` 400, `LAST_ACTIVE_DEPOT` 409,
  `BRACKET_OVERLAP` 409, `FORBIDDEN` 403, `COMPANY_REQUIRED` 403, plus the import codes below. A race on a unique
  constraint (two users at the same moment) is answered 409 with the same codes, guessed from the constraint name.

### Business rules implemented

| Area | Rules |
|---|---|
| TVA / units | code unique per company; archive refused (IN_USE) while active products use it |
| Families | name unique per company **ignoring case**; tree by `parent_id`; no cycle; archive refused while active products or active sub-families use it; unarchive refused while the parent is archived |
| Price levels | name unique (ignoring case); sorted by `sortOrder`, then name; **exactly one default**: `isDefault: true` moves the default (old one unset and flushed first, under a lock); `isDefault: false` on the default → `DEFAULT_LEVEL_REQUIRED`; the default can't be archived; an archived level can't become default; archive refused while active customers use it |
| Products | code unique per company; references must be this company's and active (an unchanged archived reference is kept); **barcode unique across products AND packagings** (checked by the app in both tables, under a per-company lock); `cost_price` never written by the API (ignored in bodies, mapped read-only) and returned **only** with `masterdata.cost.view` (absent from the JSON otherwise) |
| Packagings | `qtyPerPackage > 0` (max 3 decimals); name unique per product (ignoring case); a packaging of another product is NOT_FOUND |
| Price grid | GET = every **active** level × (base unit + each active packaging), with `priceHt` (stored or null) and `effectivePriceHt` (stored, or base × qty for a packaging, rounded to 4 decimals). PUT = the whole visible grid: cells given with a price are stored, others removed; archived levels / packagings untouched |
| Lookup | exact first: code (ignoring case), product barcode, packaging barcode (→ returns the packaging); else code / name containing the text (max 20). Active products and packagings only. Price for the level (default level if none): packaging price, else base × qty, else none (`priceSource` = `PACKAGING_PRICE` / `BASE_PRICE_X_QTY` / `BASE_PRICE` / `NONE`) |
| Customers | price level required: default level when missing; `creditLimit` null = no limit; COMPTOIR can't be archived; **my addition**: its code can't be changed either (else the protection could be removed by renaming it) |
| Company | the CURRENT company only (id never from the request); legal name, trade name, legal form, address, wilaya, commune, phone, email, RC, NIF, NIS, AI, RIB, bank, tax regime; currency read-only; logo later |
| Depots | code unique per company; the last active depot can't be archived (lock, so two simultaneous archives can't both pass) |
| Stamp duty | `validFrom`, `amountFrom` (default 0, included), `amountTo` (null = no limit, excluded, must be > from), `ratePct` 0–100, `minAmount`; two **active** brackets with the same `validFrom` must not overlap (`[0,300)` and `[300,30000)` touch, OK); checked on create, update and unarchive, under a lock |

## The JPA mapping choice (and why)

**Choice: references are plain id columns** (`Long familyId`, `Long baseUnitId`, `Long priceLevelId`...), not
`@ManyToOne`. Every company table extends a new base class:

```
AuditedEntity (created_at/by, updated_at/by)          ← existing, shared.audit
  └ CompanyScopedEntity (id, tenant_id, company_id)   ← new, shared.persistence; tenant/company set once, never updatable
      └ ArchivableEntity (active + archive()/unarchive())   ← new
          └ Product, Unit, Customer, Depot, StampDutyBracket...
```

Why not `@ManyToOne @JoinColumns({company_id, family_id})` to match the composite FK?
1. `company_id` is already a column of the entity. In a composite join it would be mapped twice, so it must be made
   read-only inside the association; Hibernate is picky about associations that mix writable and read-only columns,
   and the usual work-around is... to map `family_id` as a plain column anyway.
2. The target `(company_id, id)` is not the primary key of `product_family`, so the join must reference non-PK
   columns: more configuration, and it hides extra queries (lazy loading, N+1) behind innocent getters.
3. Later modules will point to master data (a sales line → a product). Spring Modulith forbids one module's entity to
   reference another module's entity, so those references **must** be ids. Using ids everywhere is one rule for all.
4. The composite FKs in the database stay the last guard; the services check "same company + active" first, so the
   user gets a clear `INVALID_REFERENCE` instead of a database error.

Two more choices of the same kind:
- `CompanyScopedRepository` extends the bare Spring Data `Repository`, **not** `JpaRepository`: there is no
  `findById` and no `findAll()` without a company. The only lookup by id is `findByIdAndCompanyId(id, companyId)`.
- `cost_price`: `@Column(insertable = false, updatable = false)` + Hibernate `@Generated` (reads the database default
  back after the INSERT). The stock module will be the only writer.

## The import

### Columns (French headers; `*` = required column; order free; case, accents, spaces and the `*` are ignored)

**Products**: `Code *`, `Code-barres`, `Désignation FR *`, `Désignation AR`, `Famille`, `Unité *` (unit code or French
name), `TVA *` (tax code like `TVA19`, or a rate like `19` / `19%` if exactly one active rate has it),
`Stock minimum`, one `Prix <level>` per **active** price level (`Prix Gros`, `Prix Demi-gros`, `Prix Détail`),
`Conditionnement`, `Qté par conditionnement`, `Code-barres conditionnement`.
- Family: found by name ignoring case; **created at the top level** if missing (on commit only; the preview lists
  them in `newFamilies`).
- **Prices: base-unit prices only** (my choice, as allowed): a packaging uses base price × qty until someone sets
  its own price in the grid.
- One packaging per row (optional). On update, a packaging with the same name is updated, otherwise added.

**Customers**: `Code *`, `Nom *`, `Contact`, `Adresse`, `Wilaya`, `Commune`, `Téléphone`, `Téléphone 2`, `Email`, `RC`,
`NIF`, `NIS`, `AI`, `Régime fiscal` (NORMAL / IFU), `Exonéré TVA` (oui / non), `Niveau de prix` (by name; empty =
default), `Plafond de crédit` (empty = no limit), `Délai de paiement (jours)`, `Notes`.

**Suppliers**: the same without `Régime fiscal`, `Exonéré TVA`, `Niveau de prix`, `Plafond de crédit`.

Templates (`GET .../templates/{type}.xlsx`): header row in bold, required columns marked ` *`, one example row (with an
Arabic name), code / barcode / fiscal-id columns formatted as **Text** in Excel (keeps leading zeros, no `6,13E+12`).

### Behaviour

- `mode=preview` (default): read + check everything, answer the report, write **nothing**.
- `mode=commit`: the same checks; with 0 errors everything is written; with any error → **400 `IMPORT_HAS_ERRORS`**
  and `details.report` (nothing written).
- `onExisting=error` (default): an existing code is a `DUPLICATE_CODE` error. `onExisting=update`: the row updates the
  existing product / customer / supplier, and **only non-empty cells change it** (an empty cell keeps the value).
- Report: `{type, mode, onExisting, totalRows, toCreate, toUpdate, rowsWithErrors, errorCount, errors: [{row, column,
  code, params}], errorsTruncated, newFamilies, committed}`. `row` = the row number seen in Excel (header = 1),
  `column` = the header as written in the file. At most 1000 errors listed (`errorCount` = all).
- Row error codes: `REQUIRED`, `TOO_LONG`, `INVALID_NUMBER`, `OUT_OF_RANGE`, `TOO_MANY_DECIMALS`, `INVALID_VALUE`,
  `INVALID_EMAIL`, `UNKNOWN_REFERENCE`, `ARCHIVED_REFERENCE`, `DUPLICATE_CODE`, `DUPLICATE_BARCODE`,
  `DUPLICATE_IN_FILE` (+ `firstRow`), `PACKAGING_INCOMPLETE`, `PERMISSION_REQUIRED` (a price cell without
  masterdata.prices.edit).
- File error codes: `FILE_TOO_LARGE` (413, > 10 MB), `UNSUPPORTED_FORMAT` (not .xlsx / .csv / .txt, old .xls, corrupt
  file), `EMPTY_FILE`, `TOO_MANY_ROWS` (> 20 000 data rows), `MISSING_COLUMN` (+ `columns`), `DUPLICATE_COLUMN`,
  `UNKNOWN_PRICE_LEVEL` (a `Prix X` column for an unknown / archived level).
- Numbers: `1234,56`, `1234.56`, `1 234,56`, `1.234,56`, `1,234.56` all work (if both `.` and `,` appear, the last one
  is the decimal separator).
- **xlsx**: first sheet, read with POI's streaming API (row by row, stops at 20 001 rows), numbers given as plain
  digits whatever their Excel format. Guards: file written to a temp file (POI then reads the ZIP on demand), no ZIP
  part may expand above 200 MB, secure XML parser.
- **CSV**: encoding = UTF-8 with BOM → UTF-8; valid UTF-8 → UTF-8; otherwise Windows-1252. Separator = `;` or `,`,
  whichever appears more in the header line outside quotes (`;` if equal). Arabic survives in xlsx and UTF-8 CSV
  (Windows-1252 has no Arabic letters at all).
- Spring's multipart limit is set to 10 MB per file / 11 MB per request (`application.yaml`), answered
  `FILE_TOO_LARGE` too.

## PART 3 — Tests (29 new; Testcontainers postgres:18, app as `erp_app`, MockMvc, tenants from the real CLI)

New base class `IntegrationTestBase` (one shared Spring context + container, a small JSON client `Api` over the
existing `ApiClient`, helpers to create users with a system role). `ApiClient` got `post(url)`, `upload(...)` and
`withCookie(...)`.

| Class | Tests | Proves |
|---|---|---|
| `AccountIntegrationTests` (+3) | 9 | login with `language: ar` saves it, without language keeps it, `fr` switches back, `en` → 400, failed login saves nothing; 4 wrong current passwords → 400 each and `failed_login_count` = 4, sessions untouched; 5th → **423 ACCOUNT_LOCKED**, 0 sessions left, both browsers 401, right password at login → 423, password unchanged; successful change → **new SESSION id**, new id works, old id → 401 |
| `ReferenceDataIntegrationTests` | 5 | TVA CRUD (trim, DUPLICATE_CODE, rate 120 → VALIDATION_ERROR), IN_USE with an active product, archive after the product is archived, status filters, archived TVA refused as a new reference, NOT_FOUND; units (Arabic name, IN_USE); families: tree, case-insensitive DUPLICATE_NAME, FAMILY_CYCLE (child as parent, self), IN_USE by sub-families and by products, list filter includes sub-families; price levels: CANNOT_ARCHIVE_DEFAULT, DEFAULT_LEVEL_REQUIRED, new default moves it (exactly one in the DB), sort order, IN_USE by COMPTOIR, LEVEL_ARCHIVED; a cashier reads but gets 403 on every create |
| `ProductIntegrationTests` | 5 | CRUD (cost price sent in the body ignored, stays 0 in DB), PUT = whole row, DUPLICATE_CODE, VALIDATION_ERROR, INVALID_REFERENCE (unknown family, archived unit), archive / list / unarchive; barcodes: product vs product, packaging vs product, packaging vs own product, product vs packaging, update keeps own barcode, DUPLICATE_NAME of packaging, qty 0, packaging via another product's URL → 404; list: paging (`totalItems`, `totalPages`), sort asc/desc, search code / FR / **Arabic** / barcode / **packaging barcode**, `_` literal, family filter, small list items, bad sort / size / page → 400; price grid + effective prices (35.5 × 12 = 426) and PUT replacing the grid; **lookup** by code, product barcode, **packaging barcode → packaging + price × qty** (and its own packaging price), no price, by name, unknown level, archived product not proposed; **cashier**: reads, never sees `costPrice` (absent, list / detail / lookup), 403 on create / update / archive / prices; **Gérant**: sees 12.5, can create and set prices; magasinier no cost |
| `PartnerIntegrationTests` | 2 | customers: default level, null credit limit, update (level, limit, IFU, exempt), DUPLICATE_CODE, INVALID_REFERENCE, bad tax regime / email / negative limit, search by phone / name, wilaya and level filters, sort, COMPTOIR protected (archive 409, code locked, rename OK), archive hides; cashier reads, can't create; suppliers CRUD + phone search |
| `IsolationIntegrationTests` | 2 | **owner with 2 companies** in one tenant: no company selected → 403; product / customer / family created in company 2; in company 1: same code and barcode allowed (unique per company), and 10 calls on company-2 ids (get, put, archive, prices, packagings, customer, family, unit) → **404 NOT_FOUND**; company-2 unit / family as reference → INVALID_REFERENCE; lists, lookup, families, units, settings/company only show company 1; and the reverse in company 2. **Tenant isolation**: tenant B gets 404 on tenant A's product and customer, empty lists, empty lookup, A's row untouched |
| `SettingsIntegrationTests` | 3 | company GET/PUT (RIB saved, bad tax regime, missing name), Gérant 403; depots: LAST_ACTIVE_DEPOT, create, DUPLICATE_CODE, archive PRIN once BLI exists, then BLI refused, status filters, unarchive, Gérant 403; stamp duty: touching brackets OK, BRACKET_OVERLAP (+ `otherId`) on create and update, other date OK, range / missing date → 400, open-ended bracket, archived ones don't count, unarchive re-checked, newest first, Gérant 403 |
| `EndpointPermissionTests` | 1 | every `/api/masterdata` and `/api/settings` endpoint (> 50) has `@PreAuthorize("hasAuthority('…')")` with a code that exists in `Permission` |
| `ImportIntegrationTests` | 8 | templates: headers, one `Prix` per active level (archived level disappears), Arabic example, Content-Disposition, the template itself previews with 0 errors, customers / suppliers headers, unknown type, cashier 403; **preview** lists 7 errors with the right row numbers (empty row skipped), `firstRow`, writes nothing; **commit all-or-nothing**: 1 bad row → 400 IMPORT_HAS_ERRORS, 0 products and 0 families; fixed → 3 products, one family for "Épicerie"/"épicerie", Arabic kept, prices, packaging, TVA by rate, `created_by` filled; re-import → DUPLICATE_CODE; **onExisting=update**: only given cells change, packaging added then updated by name, barcode of an existing packaging → DUPLICATE_BARCODE; **CSV**: UTF-8 with BOM `;` + Arabic + `"450,50"`, UTF-8 without BOM `,` with a quoted comma and CRLF, **Windows-1252** `;` with "Crème brûlée à l'œuf" and `1 250,00`; customers CSV (level by name, default level, `150 000,00`, IFU, oui, Arabic name and wilaya) + its errors, suppliers xlsx (text cell keeps leading zeros, number cell read as plain digits); **limits**: 10 MB + 1 byte → 413, 20 001 rows CSV and xlsx → TOO_MANY_ROWS, .xls, fake / corrupt .xlsx → UNSUPPORTED_FORMAT, empty file, MISSING_COLUMN `[TVA]`, UNKNOWN_PRICE_LEVEL, bad mode; **price permission** with a custom role (view + edit only): price cell → PERMISSION_REQUIRED, without prices → committed |

Problems met on the way (all fixed):
1. `MockMultipartHttpServletRequestBuilder` is no longer a `MockHttpServletRequestBuilder` in Spring 7: the test
   client now takes the common parent type.
2. Three mistakes in my own tests (not in the app): MockMvc re-encodes `%25` in a URL; a `null` row inside
   `List.of`; an error order and a text-vs-number cell expectation. Each time the app's answer was the correct one.

## Things noticed but NOT fixed

1. **Import speed not measured for big files.** Writes go through JPA (same entities and auditing as the API) with a
   flush/clear every 200 rows, but IDENTITY ids prevent JDBC batching: 20 000 products with 3 prices each is about
   80 000 INSERTs, maybe a minute or more. A future Nginx timeout could cut it. Option: a JdbcClient batch path for
   the import, or an asynchronous import job.
2. **No `audit_log` rows** for price changes or imports (BLUEPRINT wants important changes audited; not in the prompt).
3. Import limits by design: families are created at the top level only; packaging prices are not imported; empty
   cells never clear a value on update (a barcode or credit limit can't be removed by import); a matched archived
   product is updated but stays archived; CSV row numbers drift if a quoted value spans several lines; `1.234` is
   read as 1.234 (not 1234).
4. `ZipSecureFile.setMaxEntrySize(200 MB)` is a global POI setting (static), set when the xlsx reader loads.
5. The conflict mapping in `ApiExceptionHandler` guesses the code from PostgreSQL's default constraint names
   (`_code_key`, `barcode`...). Fine today; a renamed constraint would give `DATA_CONFLICT`.
6. Product codes are unique **exactly** (as in the database: "abc" and "ABC" are different), while family and price
   level names are unique **ignoring case** in the app only (the database index is case-sensitive).
7. Unarchiving a product does not check that its unit / TVA / family are still active.
8. Archiving a depot: users keep it in their session's depot list until their next login (same "frozen session" item
   as permissions); `user_access` rows and the cash box (`treasury_account.depot_id`) pointing to it are untouched.
9. `GET /api/settings/company` needs `platform.settings.edit` (as asked), so the Gérant can't even read the company
   info. Fine for now (documents will read it server-side); a "view" permission may be wanted for the UI.
10. The product list / detail loads all families, units and TVA rates of the company per request to show names
    (small tables, but a cache could help later); the lookup does a few small queries per hit (max 20 hits).
11. Price grid PUT deletes `product_price` rows for removed prices (a price is a setting of the product, not master
    data itself). Please confirm this is OK with the "never delete" rule.
12. `allow_negative_stock` and the logo are not in the company settings yet.
13. The templates' example row (P001 / C001) is real data: importing the template unchanged creates it.
14. `reports/` is in `.gitignore`, so this report (like the previous ones) is not in git.
15. As in earlier reports, the background `java -jar` had to be stopped by its port (8080 is free).

## In simple words

**Why company isolation is done in the app, not by RLS.** Row-Level Security filters on `app.tenant_id`, which the
transaction manager sets from the logged-in user. It is perfect between tenants: a tenant can never see another
tenant's rows. But one tenant can own **several companies** (the owner of "Démo Grossiste" may run two SARL), and the
owner is allowed to see both — just not at the same time. RLS can't know which company the user is *working in right
now*, so inside a tenant every row of every company is visible to the database. The app therefore adds
`company_id = <current company>` itself, in one place each:
- `CompanyScope.current()` gives the tenant and company of the logged-in user (never from the URL or the body);
- every repository has only `findByIdAndCompanyId(id, companyId)` — there is no plain `findById` to forget;
- every list starts with `Specs.inCompany(companyId)`;
- references in a body (familyId, unitId...) are checked to belong to the current company;
- the composite foreign keys `(company_id, x_id)` in the database are the safety net if the app ever forgets.
A row of the other company answers `NOT_FOUND`, exactly like an id that does not exist, so nobody can even learn that
it exists. The isolation tests prove both levels: company 1 vs company 2 of one owner (app), tenant A vs tenant B (RLS).

**How the all-or-nothing import works.**
1. The file is read completely first (format, size, number of rows, columns). A bad file stops here: no database work.
2. Then ONE database transaction starts. Inside it, every row is checked against what already exists (codes,
   barcodes of products and packagings, units, TVA, levels, families) and against the other rows of the file. All
   errors are collected, not just the first one.
3. If it is a preview, or if there is at least one error, the transaction is marked "rollback only": when it ends,
   PostgreSQL throws away everything (nothing was written anyway, not even a new family). The user gets the list of
   errors with row numbers. A commit with errors answers 400 `IMPORT_HAS_ERRORS` with the same list.
4. If it is a commit with zero errors, all rows are written **in that same transaction** (families, products, prices,
   packagings), then COMMIT. If anything unexpected fails in the middle (row 15 000 out of 20 000), the whole
   transaction is rolled back: the 14 999 rows already sent disappear too. So the database is always either exactly
   as before, or holds the whole file.
5. A lock on barcodes is taken at the start, so nobody else can save a conflicting barcode between the check and
   the write.

## Files changed, in simple words

**Shared kernel** (`shared`, used by every module)
- `security/CompanyScope.java`: "which tenant + company am I working in", from the logged-in user.
- `persistence/CompanyScopedEntity.java`, `ArchivableEntity.java`: base classes (id, tenant, company, active flag).
- `persistence/CompanyScopedRepository.java`: base repository without `findById`; only lookups by id + company.
- `persistence/Specs.java`, `ArchiveFilter.java`: list filters (company, status, safe "contains" search).
- `persistence/CompanyLocks.java`: per-company advisory lock for rules the database can't check alone.
- `web/Errors.java`: the common error answers; `PageRequests.java` / `PageResponse.java`: paging + sorting;
  `Inputs.java`: trim / empty = null; `FieldLimits.java`: max text lengths.
- `web/ApiExceptionHandler.java`: also answers DB constraint races (409), bad query params, missing file, upload too
  large, method-parameter validation.

**Master data** (`masterdata`)
- `common/MasterDataAccess.java`: the permission expressions + "can see cost price".
- `reference/*`: TVA rates, units, families, price levels (entity, repository, DTOs, service, controller each).
- `product/*`: product, packaging, price entities; `Barcodes` (unique across both tables); `ProductService`;
  `PriceGridService`; `ProductLookupService`; `ProductController`.
- `partner/*`: customers and suppliers (shared `Partner` mapping, `PartnerFields`, `CustomerTerms`), services,
  controllers.
- `importer/*`: reading xlsx / CSV, column matching, row checks, the three importers, templates, service, controller.

**Platform**: `settings/*` (company info, depots); `auth/AuthController`, `AuthService`, `AuthRepository`,
`AccountLockedException` (PART 1).

**Sales**: `stampduty/*` (stamp duty brackets).

**Config / docs**: `pom.xml` (POI, Commons CSV), `application.yaml` (upload limits), `.gitignore` (`build/`),
`CLAUDE.md` (frontend test commands).

**Tests**: `IntegrationTestBase`, `EndpointPermissionTests`, `SettingsIntegrationTests`,
`masterdata/ReferenceDataIntegrationTests`, `ProductIntegrationTests`, `PartnerIntegrationTests`,
`IsolationIntegrationTests`, `ImportIntegrationTests`; `AccountIntegrationTests` (+3); `platform/ApiClient` (upload,
cookie, body-less POST).

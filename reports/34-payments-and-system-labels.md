# 34 — Payments list bug + built-in reference data in the interface language

Branch: `fix/payments-and-system-labels` (from an up-to-date `main`). Not pushed, no pull request.
Frontend only: no backend change, no migration, no new dependency. Printed documents and exports are unchanged.

## 1. "null payments.instrumentStatus.null"
Cause: most list answers send an empty field as `null`; the screens only tested `undefined`.

Fixed (`null` and `undefined` now both show nothing):
| Screen | Field | Visible effect before |
|---|---|---|
| `PaymentListPage` | `instrumentStatus` | `payments.instrumentStatus.null` |
| `PaymentListPage` | `instrumentNumber` | the word `null` after the method |
| `SalesListPage` | `paymentMethod` | would show `sales.paymentMethods.null` |
| `SalesListPage` | `remainingTtc` | same pattern, made consistent |

The other `!== undefined` tests read answers that omit empty fields (`@JsonInclude(NON_NULL)`) or local state.

## 2. Built-in data
`frontend/src/i18n/systemLabels.ts` translates a seeded row only while its name is exactly the seeded one (and its code
too, when the screen has it). A renamed row shows the user's name. Texts: `systemLabels.*` in fr / en / ar; French is
today's text.

| Kind | Marker |
|---|---|
| Ready-made roles | `system_code` / `is_system` (screens that only get the role name match on the name) |
| Counter customer | code `COMPTOIR` |
| Main cash box | code `CAISSE` |
| Main depot | code `PRIN` |
| Units PCS / KG / L / M | code |
| TVA19 / TVA9 / EXO | code |
| Price levels | **none: exact name only** (developer's decision in chat, instead of skipping them) |

Limits of name matching:
- A price level a user types as exactly "Gros", "Demi-gros" or "Détail" is translated too.
- Lists that only receive a customer name (sales, payments, cheques, cash journal) match "Client comptoir" by name.
- Search still looks at the stored French text: typing "Counter" or "Wholesale" in a server search finds nothing.

Left as stored on purpose: edit forms (so a translation is never saved), the code columns and the French / Arabic name
columns of the reference screens, the audit log.

Arabic: role names and the counter customer reuse words already in `ar.json`; the other Arabic labels (price levels,
cash box, depot, storekeeper, salesperson, VAT names) are new and need a read by someone who speaks Arabic.

## Tests and checks
| Check | Result |
|---|---|
| `npm test` | 31 files, **294 tests passed** |
| `npm run lint` (Linux container) | **0 warnings, 0 errors** (182 files) |
| `npm run build` | OK |
| `.\mvnw test` | not run: backend not touched |

New: `PaymentListPage.test.tsx` (cash payment with null instrument fields), `systemLabels.test.tsx` (English
"Wholesale", renamed level, French unchanged). Changed: one test in `users.test.tsx` now clicks the Arabic role name.

## Screenshots
No password was given in this chat, so (developer's choice) fresh demo tenants were onboarded in the local dev
database. Retaken with `--lang en` in Vivaldi; git shows `invoice-en`, `products-en`, `counter-en` as changed.
`invoice-en.png` shows "Wholesale". The depot shows "Dépôt central Birtouta": the seed renames it.

## Noticed, not fixed
1. The backend already running on :8080 answered **500 on `PUT /api/settings/company`** during the seed (references
   `SNBRIS7QG8OS`, `4A1B4MJC1FY8`). The same seed passed on a fresh build started on :8081, so probably a stale running
   process; its log was not readable from this session. Restart it, and check its log if it happens again.
2. The dev database now holds a few extra demo tenants (phones 0550000034 to 0550000037; 34 and 35 are not seeded).
3. Stored texts written by the application (e.g. the cash movement label "Vente comptoir") stay French.
4. The TypeScript types say `field?: T` where the API can send `null`; declaring `| null` would let the compiler catch
   this bug.

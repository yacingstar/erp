# 30 — Demo data script (through the real HTTP API)

Branch: `feature/demo-data`. Nothing changed in `backend/` or `frontend/src`. No SQL. No new dependency.

## What was added

| File | What | Why |
|---|---|---|
| `tools/seed-demo/seed.mjs` | The script (plain JavaScript, Node built-in `fetch` + `node:util` `parseArgs`). | One command fills a fresh tenant through the same REST endpoints as the SPA, so every rule runs (stock moves, CMUP, numbering, balances, permissions). |
| `tools/seed-demo/data.mjs` | The invented catalogue: company details, depots, users, 8 families, 62 products (FR + AR names), 25 customers, 8 suppliers. | Data kept apart from the logic, easy to read and change. |
| `CLAUDE.md` | Section 2: Spring Boot 4.2.0 / Spring Modulith 2.2.0 (as in the pom). Section 3: new "Demo data" steps. | Asked by the prompt. |
| `reports/30-screens/` | The FR and AR PDF of invoice FA-2026-00001 of the demo tenant. | Print samples (no screenshots possible, see below). |

How the script works, in simple words:
- **Login like the SPA** (`frontend/src/api/client.ts`): `GET /api/auth/csrf`, `POST /api/auth/login`, a new CSRF token after
  login, the CSRF header on every POST/PUT/DELETE, one retry on `403 CSRF_INVALID`. Node has no browser cookie store, so a
  tiny cookie jar keeps the `SESSION` / `XSRF-TOKEN` cookies. If `/me` says `mustChangePassword`, it needs
  `--new-password` and calls `POST /api/auth/change-password` (tested with a demo user: without the option it stops with
  a clear message, with it the password is changed). It must be the tenant **owner** (otherwise it stops: exit 1).
- **Guard**: `GET /api/masterdata/products?status=all` — if the tenant has any product it prints why and exits 1.
- **Deterministic**: a fixed seed (mulberry32). Document dates are "day 0 = 90 days before today … day 90 = today", so
  every run gives the same data shifted to the day it runs. Two runs (tenants 6 and 7) printed identical counts.
- **A day-by-day agenda**: tasks are run in date order; a task can plan later ones (order → receipt 1–2 days later →
  invoice → payment). The script keeps its own copy of the stock per depot, so it only sells what is there (no
  `INSUFFICIENT_STOCK`), and asks `GET /sales/customers/{id}/exposure` before selling on credit to a customer with a
  limit (like the screen does).
- **Fails loudly**: the first API error stops it with exit 1 and prints status, code, message, details, the call and the
  request body. Wrong options: exit 2.

## What it creates (final run, tenant "Démo Grossiste (vitrine)")

- Company settings for the prints: trade name, SARL, address in Oued Smar (Alger), phone, e-mail on `example`, fake
  RC/NIF/NIS/AI/RIB, capital 10 000 000 DA, max discount 10 %. TVA rates were already there (onboarding).
- 3 stamp-duty brackets (1 % / 1.5 % / 2 %) — **illustrative only**, the real ones must come from the current Loi de
  Finances (BLUEPRINT): without brackets the cash invoices would have no droit de timbre at all.
- Depots: the onboarding depot renamed "Dépôt central Birtouta" (code PRIN kept), new "Dépôt Blida" (BLI).
- Treasury: cash box Blida, a bank account and a CCP account; +12 000 000 DA "apport des associés" on the bank.
- 2 users: "Karim Vendeur (démo)" (role Commercial, all depots), "Nadia Magasinière (démo)" (Magasinier, Blida). Their
  logins are `0770` + tenant id on 4 digits + `01`/`02` (logins are unique across ALL tenants); the temporary passwords
  are printed at the end.
- 8 families, 62 products (Arabic names, EAN-13 barcodes in the GS1 200–299 "internal use" range so they can never be a
  real product, packaging "Carton de N" / "Pack de 6" with its own barcode, sacks sold by the unit), a minimum stock,
  6 products with lots + expiry (UHT milk, powdered milk, processed cheese, cream), price grid on the 3 levels (Gros
  +12 %, Demi-gros +18 %, Détail +30 % on cost) for the unit and the carton.
- 25 customers in Alger / Blida / Boumerdès / Tipaza (superettes, épiceries, restaurants, one IFU fast-food), 12 with a
  credit limit, terms 0/15/30 days, 3 profiles: pays on time / late and partly / not at all; 3 opening balances (old
  debts). 8 suppliers.
- Printed summary of the final run:

```
      1  cancelled customer payments          1  inventory counts
      1  cancelled delivery notes             3  opening balances
      1  cancelled proformas                 15  proformas
      1  cancelled purchase orders            1  purchase credit notes (returns)
      1  cash sessions closed                11  purchase invoices
      1  cash sessions open                  12  purchase orders
      1  cheques bounced                     11  purchase receipts
      9  cheques cleared                      2  sales credit notes
     12  cheques deposited                   64  sales invoices (direct)
      4  counter sales (CARD)                29  sales invoices (from BL)
     16  counter sales (CASH)                 3  sales invoices (from proforma)
      4  customer payments (CARD)             1  stock transfers
     34  customer payments (CASH)             7  supplier payments (CHEQUE)
     12  customer payments (CHEQUE)           2  supplier payments (TRANSFER)
      2  customer payments (TRAITE)           2  draft sales invoices
     12  customer payments (TRANSFER)         1  draft purchase orders
     35  delivery notes (BL)
  -> 170 sales documents, 36 purchase documents.
```
  (plus the master data counts above). The final run also printed "1 cash sessions opened": that line was a double count
  of the first session and was removed from the script after the run.

Details of the flows: purchase order → receipt (lots for tracked products, one cream lot expiring in 20 days) → invoice
→ transfer/cheque payment (one supplier paid 50 % only, the oils restock unpaid, the drinks restock due in the next
days); one order cancelled; one return of damaged cans to the supplier (avoir). Sales: proformas converted to BL or
invoice (some left open, one cancelled), BL invoiced weekly per customer, direct invoices (some "espèces" with stamp
duty), one BL cancelled, 2 sales credit notes (goods returned / price gesture). Payments in espèces, chèque, virement
(bank or CCP), traite, carte; cheques deposited weekly then cleared, one bounced; one payment typed with a wrong amount,
cancelled, then typed again. One transfer central → Blida (whole range, by lot for tracked products), then Blida
customers are served from Blida. One inventory count (10 products, small differences). Today: cash session 1 (opened
at the start with 20 000 DA, it received the cash payments) gets 12 counter sales and is closed with a −150 DA
difference; session 2 is opened and 8 counter sales are left in it, as in a shop right now.

## The exact commands (as run here)

```
cd backend
java -jar target\backend-0.0.1-SNAPSHOT.jar onboard-tenant --name "Démo Grossiste (vitrine)" --company "Démo Grossiste SARL" --owner-name "Propriétaire Démo" --owner-phone 0550000030 --owner-email demo30@example.dz --subscription-until 2027-12-31
cd ..
node tools/seed-demo/seed.mjs --base-url http://localhost:8080 --login 0550000030 --password <printed password>
```
On a clean database use the CLAUDE.md values (phone 0550000001), see CLAUDE.md section 3 "Demo data".

**Time taken: 55 s** (934 API calls, exit 0). Test runs before it: 39–47 s.
**Second run on the same tenant**: refused, exit 1:
`REFUSED: This tenant already has 62 product(s): the demo script only runs on a FRESH demo tenant (onboard a new one with onboard-tenant). Nothing was changed.`

## What I saw (checks "as a user")

No browser is installed on this machine (no Edge, Chrome or Firefox found), and adding Playwright/Puppeteer would be a
new dependency, so **I could not open the screens nor take screenshots**. I started `npm run dev` (Vite 8.3.8, ready on
5173, index page served) and called, **through the Vite proxy on port 5173**, the endpoints each screen calls, as the
demo owner:
- **Dashboard** (`/api/dashboard`): today 20 documents, 70 315.50 HT; month 406 877.52 HT; margin 9.56 %; receivables
  3 069 025.18 of which 1 459 056.72 overdue (16 customers); payables due in 7 days 311 523.91 (1 invoice); stock: 10
  depot/product pairs below the minimum, 1 lot expiring (2026-12-27); cash 2 418 426.53 on 2 boxes; sales chart: 22 of
  the last 30 days with sales; top products and top customers filled.
- **Product list**: 62 products, e.g. `BOI-001 | 2000000000312 | Eau minérale 1,5 L | مياه معدنية 1.5 لتر | Boissons |
  TVA 19 | CMUP 30.3396` (CMUP moved by the restock at +3 %).
- **Customer statement** C006 Épicerie du Marché (a "bad payer"): opening balance 80 000, then 3 invoices, closing
  366 477.01; C003 (late payer): 7 lines, invoices and payments, closing 187 218.37.
- **Journal des ventes** (`/api/reports/sales`, last 90 days): 118 documents, 6 639 290.72 HT, TVA 891 952.19,
  7 531 242.91 TTC, one row per day.
- **Printed invoice** FA-2026-00001 (Épicerie El Baraka, 6 lines in cartons, TVA 0/9/19 %, stamp duty 7 055.39 because
  paid in espèces, total 359 824.65 DA): I opened both PDFs. FR: company header with RC/NIF/NIS/AI/capital/RIB, customer
  block, lines, TVA table, amount in words. AR: right-to-left layout, Arabic labels and Arabic product names, amount in
  words in Arabic. Saved in `reports/30-screens/`.

## What the API did not allow / limits (backend not changed)

- **A validated invoice cannot be cancelled** (`409 NOT_CANCELLABLE`: "faites un avoir"), which is the documented rule.
  The cancelled documents are therefore a BL, a proforma, a purchase order and a payment.
- **Past dates are accepted** for purchases, sales, payments, transfers, counts and opening balances. They are NOT for:
  counter sales (`POST /sales/counter` has no date: always today), cash sessions, treasury movements (the bank funding),
  cheque deposit / clear / bounce (done "now" by the API even though, in the story, they happen during the period).
- There is **no sales order** document type: the chain is proforma (devis) → BL → invoice.
- Documents are all created by the owner: the 2 demo users must change their temporary password before they can do
  anything, so the script does not log in as them.

## Noticed, not fixed

- The dashboard tile "sous le minimum" (and the stock-levels filter) counts every depot × product pair, also a product
  that was **never** in that depot (no stock row = 0 < minimum). Before I gave Blida the whole range in the transfer, it
  showed 56 for a demo with 5 really short products. It may be intended (same query as the screen), worth a decision.
- Packagings have no Arabic name: the AR invoice shows "Carton de 12" in French. The company and customer names have no
  Arabic field either (expected: legal names).
- The onboarding owner is not forced to change the printed password (`mustChangePassword` is false for the owner).
- My dev database now holds 7 tenants: id 1 "Démo Grossiste" (0550000001, half-filled by my first attempt, which
  stopped on `NOT_CANCELLABLE`), ids 2–6 "Essai seed 11…15" (test runs) and id 7 "Démo Grossiste (vitrine)" (the final
  demo). They can be suspended with `update-tenant --tenant-id N --status SUSPENDED`; I left them as they are.

## Tests

`npm test` and `.\mvnw test` not run (nothing changed in backend/ or frontend/). `node --check` on the script: OK. The
real checks are the runs above (final run exit 0, second run exit 1, wrong options exit 2, forced password change path).

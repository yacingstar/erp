# 21 — Payments, cheque portfolio, cash sessions, statements and aging screens (V17)

Status: **all checks green → committed on `feature/payments-frontend`, merged `--no-ff` into `main`, branch deleted.**
(Commit `0da7cd9` "Add payments, cheque portfolio, cash sessions, statements and aging screens (V17)", merge `6426920`.)

> **V17, not V16**: the prompt asked for "one migration V16", but `V16__payment_instrument_dates.sql` already exists
> (report 20). The new migration is `V17__cash_adjustments_and_payment_snapshot.sql`, and the commit message says V17.

## Results in one table

| Check | Result |
|---|---|
| `.\mvnw -q compile` | exit 0 |
| `.\mvnw test` | **Tests run: 382, Failures: 0, Errors: 0 — BUILD SUCCESS** (377 before + 5 new), 7 min 21 s |
| `npm run lint` (oxlint) | 0 warnings, 0 errors |
| `npm test` (vitest) | **25 files, 244 tests passed** (221 before + 23 new), 3 min |
| `npm run build` | OK, **no big-bundle warning** (largest chunk 435 kB, unchanged; PaymentEditorPage 17 kB, own lazy chunks) |
| Live run (compose, backend, Vite proxy, Python/urllib = curl) | V17 applied on the dev database; open the caisse → counter sale in cash → expense → close with a difference → **box balance = counted**. Servers stopped (8080 and 5173 free) |

**One migration: V17. No dependency added** (nothing new in `pom.xml` / `package.json`).

## PART 1 — backend

| Item | What I did |
|---|---|
| a) Cash box = real cash | `CashSessions.open`: `openingAmount` is now optional (null = the box balance). Another amount than the balance writes an OTHER_IN / OTHER_OUT **« Écart de caisse (ouverture) »** of the gap. `close`: a non-zero difference writes **« Écart de caisse (clôture) »** (= counted − expected) while the session is still open, so the balance = the counted cash. V17 links both rows to the session (`cash_session.opening_movement_id` / `closing_movement_id`, composite FKs, unique); they are **not** part of `expected = opening + other movements` nor of the report's totals by kind, are flagged `adjustment: OPENING / CLOSING` in every movement list, and can't be cancelled. `GET /treasury/cash-accounts` now gives each box's `balance` (the amount proposed); a session gives `openingAdjustment` / `closingAdjustment`. Rule in BLUEPRINT (Payments rules) + a question in the Accountant checklist (« Écarts de caisse ») |
| b) Cash never below 0 | `TreasuryLedger`: every movement taking money **out** of a CASH account (expense, other out, transfer out, payment out, reversal of money received — e.g. cancelling a cash receipt) → **409 `INSUFFICIENT_CASH`** `{treasuryAccountId, accountCode, balance, requested}`. The account row is locked (`FOR NO KEY UPDATE`) while the balance is read, so two outflows of the same box are checked one after the other. Adjustments are not checked. Bank / CCP accounts are not checked |
| c) Cancel a movement | **`POST /api/treasury/movements/{id}/cancel {reason}`** (treasury.edit): EXPENSE / OTHER_IN / OTHER_OUT → its exact reversal; TRANSFER_IN or TRANSFER_OUT → the reversal of **both legs**; label « Annulation : <reason> ». Refused with `NOT_CANCELLABLE` for payments' movements (cancel the payment), reversals, adjustments, already cancelled; with `CASH_SESSION_CLOSED` when a cash-box leg's session is no longer open (even if a new session is open). Movements now say `reversed: true/false` |
| d) Counter credit check | `SalesCreditCheck.applies`: a counter sale is checked **only when `paymentMethod = TERM`** |
| e) Payment snapshot | V17: `payment.partner_name / address / wilaya / rc / nif / nis / ai`, copied at validation (`PaymentActions.validateLocked`), CHECK « not a draft ⇒ snapshot ». Old validated payments back-filled with the current partner data (RLS `NO FORCE` / `FORCE` in the same transaction, as V13 / V14). The receipt PDF prints the snapshot (a draft: the current data) |
| f) BLUEPRINT pending | the two items added: refunds (OUT to a customer / IN from a supplier) and credit note on an already paid invoice |
| extra | `GET /api/payments/payments?treasuryAccountId=` (the "account" filter the list screen needed did not exist) |

## PART 2 — screens (menu « Paiements & trésorerie »)

| Menu entry | URL | Permission |
|---|---|---|
| Encaissements / Décaissements | `/app/payments/receipts`, `/disbursements` (+ `/{id or new}`) | payments.view (write: payments.receive / payments.pay) |
| Chèques & traites | `/app/payments/instruments` | payments.view |
| Caisses | `/app/payments/cash` | treasury.view **or** treasury.cash_session |
| Comptes de trésorerie | `/app/payments/accounts` | treasury.view (edit: treasury.edit) |
| Relevés | `/app/payments/statements?partnerType=&partnerId=` | payments.view |
| Créances clients / Dettes fournisseurs | `/app/payments/receivables`, `/payables` | reports.finance |

- **Payment list**: shared `DocumentListPage` (q = our number or cheque number, status, dates) + partner, method, account;
  method + cheque number + portfolio status; advance (unallocated) in orange.
- **Payment editor**: partner, date, method (segmented), amount, account **filtered by the method** (CASH → cash boxes,
  TRANSFER / CARD → BANK / CCP, cheque / traite received → no account, paid → optional bank; one fitting account is
  chosen by itself), cheque / traite fields (number + bank required, due date required for a traite, drawer), notes.
  **Allocation table**: open invoices + the opening balance with their remaining, one amount per row, « Répartir
  automatiquement » (oldest due first, the server's order), « Tout effacer », allocated / **advance** shown, rows above
  their remaining and totals above the payment in red (nothing sent). Actions: Enregistrer / Valider (confirmation with
  amount and advance) / Supprimer le brouillon / Annuler (reason) / **Imprimer** (FR / AR / bilingue, the shared
  `PrintMenu`) / « Relevé ». Validated: its allocations with « Désaffecter », and its free advance can be allocated
  (same table) with « Affecter l'avance ».
- **Portefeuille**: tabs En portefeuille / Remis en banque / Encaissés / Impayés / Échéances proches (10 days);
  multi-select (the header checkbox selects all), selection total, « Remettre en banque » (one deposit call, choose the
  bank account), « Encaissé », « Impayé » (reason), each with a confirmation. Double-click a row → the payment.
- **Caisses**: one card per box: open / closed tag, balance, « Ouvrir la caisse » (balance proposed, the gap shown
  before confirming), the current session (opened at, opening + its adjustment, cash counter sales, totals by kind,
  expected so far, the movements), « Dépense », « Versement en banque », « Annuler le mouvement » (reason), « Clôturer »
  (counted → the difference shown before confirming), « Sessions passées » with their report.
- **Comptes de trésorerie**: the shared `ListPage` + `EntityDrawer` (kind fixed after creation, depot required for a cash
  box), balance and session columns; archive refusals come with their reason.
- **Relevés**: customer / supplier switch, partner, date range, the running balance table (kind tags: Impayé in red),
  totals, opening / closing balance, PDF FR / AR / bilingual. « Relevé » button on the customer / supplier side form and
  on every payment; a click on an aging row opens it too.
- **Créances / Dettes**: aging at a date (today by default): not due, 0-30, 31-60, 61-90, 90+, total due, advances,
  balance, totals row.
- **Invoices** (sales and supplier): « Non payée / Partielle / Payée » tag and « Reste à payer » in the lists and editors,
  « Encaisser » / « Payer » button → a new payment for that partner, amount = the remaining, allocated to that invoice.
- **Customer / supplier form**: « Solde initial » tab (date + amount, already paid / remaining, delete when nothing is
  paid on it); hidden for COMPTOIR.
- **Import wizard**: the template step explains the « Solde initial » / « Date solde initial » columns (customers and
  suppliers).
- **All new error codes in FR + AR** (17 + 4 import row codes); amounts in the messages are formatted (« 1 000,00 DA »).
  `NOT_CANCELLABLE`'s text is now general (it was about invoices only). RTL works through the existing locale provider.

## PART 3 — counter screen

- The depot's cash box session is read (`/treasury/cash-accounts`, for users with treasury.cash_session or
  treasury.view). **Closed**: a red banner « Caisse fermée » + « Ouvrir la caisse » (with treasury.cash_session) and,
  for Espèces, the big button becomes « Ouvrir la caisse » (F9 opens the same dialog, balance proposed). Card / cheque /
  transfer sales stay possible with the box closed (the server allows them). **Open**: « Caisse CAISSE ouverte —
  espèces attendues : … », refreshed after every sale. `NO_OPEN_CASH_SESSION` from the server shows the banner too.
- Espèces (amount given → change, as before); **Chèque**: number, bank, due date required (red, nothing sent), drawer
  optional — all sent in the request; **Carte / Virement**: an account select when there are several BANK / CCP accounts;
  **À terme**: only for a chosen customer (not offered, not in the F4 cycle, for the Client comptoir).

## PART 4 — tests

| File | Tests | Proves |
|---|---|---|
| backend `payments/CashRulesIntegrationTests` (new) | 5 | open 1000 on a 0 box → +1000 « Écart de caisse (ouverture) », expected not counted twice; sale + expense → expected 1069, report totals without the adjustment; close at 1060 → −9 « clôture », **balance = 1060 = counted**; next opening proposes 1060 (no adjustment); fewer coins → −60; adjustment not cancellable; box archived at 0. INSUFFICIENT_CASH for expense, other out, transfer out (no leg written), payment OUT (stays a draft, no number), cancel of a cash receipt with an empty box; exactly the balance allowed; banks not checked. Cancel: reason required, cashier 403, exact reversal in the same session, `reversed` flag, once only, a reversal not cancellable, transfer → both legs, payment movement refused, OTHER_IN refused when the cash left, closed session refused (also with a new one open), bank movement any time, 404. Counter: CASH / CHEQUE over the limit accepted, TERM → confirmation then OK. Snapshot: draft none, validated has name / address / wilaya / NIF, customer renamed → the receipt PDF still prints the old name and NIF, a new draft the new one |
| backend changed | — | `CashSessionIntegrationTests` (balance now includes the opening cash: 1027 then 1020 after closing; history 7 rows), `InstrumentIntegrationTests` (the new session opens at the balance, else the reversal would be INSUFFICIENT_CASH), `SalesScreensBackendIntegrationTests` (the counter credit test now sells TERM), `SalesControlsIntegrationTests` (its SQL-inserted validated payments get a `partner_name`) |
| `payments/allocation.test.ts` (new) | 8 | oldest due first incl. the opening balance; 2 700 → 500 + 2 000 + 200; more than due → advance; cents exact; row / total errors; request shape; draft read back; opening gap and closing difference; which movements can be cancelled |
| `payments/payments.test.tsx` (new) | 10 | auto-allocate in the editor + advance + POST body (account chosen by itself); row above remaining shown; cheque fields required, no account for a received cheque; « Encaisser » prefill (amount + row); validated: allocate the advance + unallocate; sales invoice « Partielle » + remaining + « Encaisser » → `/app/payments/receipts/new?partnerId=3&invoiceId=5`; portfolio batch deposit (2 cheques, chosen bank, one call) and the « Échéances proches » query; cash: open with proposed amount and gap, expense, close with the difference preview (nothing sent before confirming); statement table, closing balance, PDF URL |
| `sales/counter.test.tsx` | +5 | closed caisse banner, no Encaisser, F9 opens the dialog (1000 proposed), no sale sent; open session shows expected cash; NO_OPEN_CASH_SESSION banner text; cheque fields required then sent; À terme hidden for Client comptoir and not in F4 |
| `layout/menuEntries.test.ts` | changed | the 8 payment entries by permission (Caisses with either permission); 30 entries |

**`vite.config.ts`: `maxWorkers: 2`.** With the default (one worker per CPU, 12 here) `npm test` failed: the first test
of 10 files took 30–140 s and timed out (the overload already described in reports 17 / 19, now systematic with 25
files). With 2 workers the whole suite is green in 3 minutes. Test configuration only, not asked by the prompt — tell me
if you prefer another value.

## PART 5 — live run (dev database, demo owner, through `http://localhost:5173`)

| Step | Answer |
|---|---|
| startup | `Successfully validated 17 migrations`, `Migrating schema "public" to version "17 - cash adjustments and payment snapshot"`, started in 40 s |
| login / me | 200, Propriétaire Démo, depot PRIN |
| cash box CAISSE | balance 0, no open session |
| open with 5 000 | 201, adjustment **+5 000** « Écart de caisse (ouverture) », balance 5 000 |
| counter sale CASH, 2 × SUC-1KG | 201, **FA-2026-00005**, TTC 207,10, PAID (payment RC-2026-00001) |
| expense 200 « Carburant (test live) » | 201, −200 |
| expense 999 999 | **409 INSUFFICIENT_CASH** |
| report | expected **5 007,10**, cash sales 1 / 207,10, movements total 7,10 |
| close counted 4 997,10 | difference **−10,00**, closing adjustment −10,00 |
| box balance after closing | **4 997,10 = counted** ✔ |
| SPA routes `/app/payments/{receipts,…,payables}` | 200 |

**Dev data created (validated documents can't be deleted):** invoice FA-2026-00005 (2 × SUC-1KG, stock −2), payment
RC-2026-00001, one closed session on CAISSE with its two adjustments and an expense; **the CAISSE now holds 4 997,10**
(open it with the real cash: the gap will be adjusted). Existing validated payments got their snapshot from V17.

I could not click through the screens in a real browser: they are checked by the jsdom tests, the build and the calls
above — please try the scenario below once in FR and AR.

## Try it: open caisse → counter sales → a customer pays 2 invoices by cheque → deposit → clear → one bounces → statement → close

```
docker compose up -d            # repo root
.\mvnw spring-boot:run          # backend\
npm run dev                     # frontend\ -> http://localhost:5173, login 0550000001
```
1. **Paiements > Comptes de trésorerie**: create a BANK account « BNA » (Nouveau compte, type Banque).
2. **Paiements > Caisses**: CAISSE is « Fermée », balance 4 997,10. « Ouvrir la caisse »: 4 997,10 is proposed; type
   5 000 → « Écart de 2,90 … » is shown; confirm. The card shows the session, expected 5 000,00.
3. **Ventes > Vente comptoir**: the header says « Caisse CAISSE ouverte — espèces attendues ». Scan a product, F9 in
   Espèces (amount given → change). Do a second sale. The expected cash grows after each sale. Press F4: Chèque asks
   number / bank / due date; À terme is not offered for the Client comptoir (F2 → CL-DEMO: it appears).
4. **Ventes > Factures**: two validated invoices of CL-DEMO show « Non payée ». **Paiements > Encaissements > Nouvel
   encaissement**: client CL-DEMO, method Chèque, number CH-1, bank BADR, amount = the two invoices; « Répartir
   automatiquement » fills the oldest first; Valider → RC-…; Imprimer (Bilingue). The invoices now say « Payée ».
   Do a second cheque CH-2 the same way for another invoice (or use « Encaisser » on an invoice: the amount is
   prefilled).
5. **Paiements > Chèques & traites**, tab En portefeuille: tick both, « Remettre en banque » → choose BNA → both move to
   « Remis en banque ». Tick CH-1 → « Encaissé »: BNA's balance rises. Tick CH-2 → « Impayé », reason « Provision
   insuffisante »: its invoice is « Non payée » again.
6. **Paiements > Relevés** (or « Relevé » on the client form): CL-DEMO shows the invoices, both payments, and the red
   « Impayé » line raising the balance again; print it in العربية.
7. **Paiements > Créances clients**: CL-DEMO's row (click → the statement).
8. **Caisses**: « Dépense » 100 « Carburant »; cancel it (« Annuler le mouvement », reason); « Clôturer », count less than
   expected → the difference is shown before you confirm; after closing the balance = what you counted.
9. Switch to العربية: every screen right to left.

## Things noticed but NOT fixed

1. **A cashier can't choose the bank account of a card / transfer counter sale**: the account list needs treasury.view
   (the cashier only has treasury.cash_session); with several BANK / CCP accounts the server answers VALIDATION_ERROR on
   `treasuryAccountId`. An endpoint « bank accounts for the counter » (sales.counter) would fix it.
2. **Cash adjustments are OTHER_IN / OTHER_OUT**, like the prompt asked; recognising them relies on the session links
   (V17). A dedicated kind (`CASH_DIFFERENCE`) would be clearer for v2.0 accounting (question in the accountant
   checklist).
3. Sessions opened **before V17** have no opening adjustment: closing them still adjusts the balance to the counted cash
   from their (old) expected amount, so the first new-style opening may show a big gap — that is the correction.
4. Cancelling a **cash payment** now needs the cash in the box (INSUFFICIENT_CASH), because the box can't go below 0.
5. « Encaissé » / « Impayé » on several cheques are one call each (no batch endpoint): if one is refused, the earlier
   ones stay done (the message says how many).
6. A payment prefilled by « Encaisser » counts as « unsaved »: leaving it before saving asks for confirmation (the
   shared `useLeaveGuard`), even though the user typed nothing.
7. Statement PDFs use the company default language for the main button; a supplier statement PDF has no « Relevé »
   button on the purchase invoice (only on the supplier form / payments / aging).
8. Pending hardening still open (report 20): reversal rows keeping the original's kind, transfer legs checked by a
   trigger; aging `asOf` only moves the buckets; refunds and credit note on a paid invoice (now in BLUEPRINT pending).
9. Arabic texts (~240 new keys) are mine: covered by the native-speaker review item (ar.json).
10. My edit scripts wrote some files with CRLF line endings in the working copy (Git stores them as LF: no effect on
    the repository).
11. `reports/` is in `.gitignore`: this report is not in git (as before).

## Files changed, in simple words

**Backend**
- `V17__cash_adjustments_and_payment_snapshot.sql`: links a cash session to its two « Écart de caisse » movements; the
  partner snapshot columns on `payment` (+ back-fill and the « validated ⇒ snapshot » CHECK).
- `treasury/TreasuryLedger`: the « no cash below 0 » check, adjustments without that check, reversal of one movement.
- `treasury/CashSessions`, `CashSession`: proposed opening amount, the two adjustments, expected without them.
- `treasury/TreasuryMovements`, `TreasuryController`, `TreasuryDto`: cancel a movement (both legs of a transfer),
  `reversed` / `adjustment` on movements, `balance` on cash boxes, adjustments on sessions.
- `payment/Payment`, `PaymentActions`, `PaymentReads`, `PaymentPrintService`: the snapshot taken at validation and
  printed; `treasuryAccountId` list filter (`PaymentController`).
- `sales/document/SalesCreditCheck`, `SalesCounterService`: credit check of a counter sale only when « à terme ».
- Tests: `CashRulesIntegrationTests` (new) and the four adjusted classes.

**Frontend**
- `payments/` (new): `types`, `api`, `allocation` (+ test), `AllocationTable`, `accountOptions`, `paymentLogic`,
  `cashLogic`, `ReasonModal`, `InstrumentStatusTag` (also the paid tag), `PaymentListPage`, `PaymentEditorPage`,
  `InstrumentsPage`, `CashBoxesPage`, `OpenSessionModal`, `TreasuryAccountsPage`, `StatementPage`, `AgingPage`,
  `OpeningBalanceTab`, `payments.test.tsx`.
- `sales/CounterPage` + `counterPayment.ts`: session banner / open, cheque fields, bank select, no À terme for Comptoir.
- `sales/SalesListPage`, `SalesEditorPage`, `types`; `purchases/PurchaseListPage`, `PurchaseEditorPage`, `types`: paid
  tag, remaining, Encaisser / Payer.
- `masterdata/PartnersPage` (Solde initial tab, Relevé), `import/ImportWizard` (columns explained).
- `router.tsx`, `layout/menu.ts` (+ `orPermissions`), `auth/RequirePermission` (+ `anyOf`): the 8 new screens.
- `i18n/fr.json`, `ar.json`, `errorMessage.ts` (formatted amounts); `vite.config.ts` (2 test workers).
- **BLUEPRINT**: 5 new rows in « Payments rules », the cash-difference question for the accountant, 2 pending items.

## In simple words: why the cash box writes « Écart de caisse » movements

Before, the box's balance in the software (sum of its movements) and the cash really in the drawer could drift apart:
the opening amount was only a number on the session, and a missing 10 DA at closing was only noted. Now the software
**writes the difference as a movement**, both at opening and at closing. So, at any moment, « balance of CAISSE » = the
cash the cashier counted last time + what happened since. That is what lets the box refuse an expense bigger than the
cash in it (it can't go below 0), lets an empty box be archived, and makes the next opening simple: the software
proposes exactly what should be in the drawer, and if the cashier counts something else, the gap is recorded — with
who, when and how much — instead of disappearing.

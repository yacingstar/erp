# 20 — Payments, allocations, cheques / traites, cash sessions, statements, aging (V16)

Status: **all checks green → committed on `feature/payments-backend`, merged `--no-ff` into `main`, branch deleted.**
(Commit `1b4788f` "Add payments, allocations, cheques/traites, cash sessions, statements, aging", merge `270a20f`.)

## Results in one table

| Check | Result |
|---|---|
| `.\mvnw -q compile` | exit 0 |
| `.\mvnw test` | **Tests run: 377, Failures: 0, Errors: 0 — BUILD SUCCESS** (359 before + 18 new) |
| `ModularityTests` | green (payments → sales / purchases / masterdata / platform / printing; nothing points back to payments) |
| frontend `npm test` | **23 files, 221 tests passed** (unchanged: PART 0 touches nothing in the frontend) |
| frontend `npm run build` / `npm run lint` | OK (largest chunk 435 kB, unchanged) / oxlint exit 0 |
| App start on the dev database | `Successfully validated 16 migrations`, `Migrating schema "public" to version "16 - payment instrument dates"`, `Started BackendApplication in 34.0 s`; stopped afterwards (port 8080 free) |
| Sample | `reports/sample-statement.pdf` = statement of CL-DEMO "Supérette El Amel" (200, application/pdf, 27 639 bytes): 3 invoices, closing **4 345,05 DA** — and `GET /api/sales/customers/7/exposure` gives the same balance **4345.05**. Anonymous `GET /api/payments/payments` → 401 |

**One migration: `V16__payment_instrument_dates.sql`** (`payment.deposited_at / deposited_by / cleared_at / cleared_by`
+ a CHECK: only cheques / traites have them). **No dependency added.** Dev data: nothing created (the sample statement
only reads).

## PART 0 — the currency word on PDFs

One place: `printing.internal.PrintLabels.currency(code, arabicPage)` → DZD = **« DA »** on French and bilingual pages,
**« دج »** on Arabic pages (another currency prints its ISO code). Used by the totals, the capital social, receipts and
statements. Test (PDF text check): FR has `1 442,28 DA` and no `DZD`; AR has the amount next to `دج` (PDFBox writes a
right-to-left run in any order, so `PdfDoc.hasArabicAmount` accepts the four orders) and no `DZD` / ` DA `; bilingual
has `1 442,28 DA`.

## Endpoints

| Method | Path | Permission |
|---|---|---|
| GET | `/api/treasury/accounts?kind=&status=` (with balance, open session) | treasury.view |
| GET · POST · PUT | `/api/treasury/accounts/{id}` · `/api/treasury/accounts` · `/{id}` | view · treasury.edit |
| POST | `/api/treasury/accounts/{id}/archive` · `/unarchive` | treasury.edit |
| GET | `/api/treasury/accounts/{id}/movements?from=&to=&page=&size=` | treasury.view |
| POST | `/api/treasury/movements {accountId, kind EXPENSE\|OTHER_IN\|OTHER_OUT, amount, label}` | treasury.edit, or treasury.cash_session on a cash box |
| POST | `/api/treasury/transfers {fromAccountId, toAccountId, amount, label}` | treasury.edit |
| GET | `/api/treasury/cash-accounts` (the user's cash boxes + open session) | treasury.view or treasury.cash_session |
| POST | `/api/treasury/cash-sessions {accountId, openingAmount, notes}` | treasury.cash_session |
| GET | `/api/treasury/cash-sessions?accountId=&status=` · `/current?accountId=` · `/{id}` (report) | treasury.view or treasury.cash_session |
| POST | `/api/treasury/cash-sessions/{id}/close {countedAmount, notes}` | treasury.cash_session |
| GET · POST · PUT · DELETE | `/api/payments/opening-balances` (`?partnerType=&partnerId=`), `/{id}` | view: treasury.view or payments.view; write: treasury.edit |
| GET | `/api/payments/payments?direction=&status=&method=&customerId=&supplierId=&from=&to=&q=&instrumentStatus=` · `/{id}` | payments.view |
| POST · PUT · DELETE | `/api/payments/payments` (draft + `allocations` / `autoAllocate`) · `/{id}` | IN: payments.receive, OUT: payments.pay |
| POST | `/api/payments/payments/{id}/validate` · `/allocate` · `/unallocate` | same |
| POST | `/api/payments/payments/{id}/cancel {reason}` | payments.cancel |
| GET | `/api/payments/payments/{id}/pdf?lang=` (Reçu de paiement / Bon de décaissement) | payments.view |
| GET | `/api/payments/instruments?instrumentStatus=&direction=&method=&dueWithinDays=` | payments.view |
| POST | `/api/payments/instruments/deposit {paymentIds, treasuryAccountId}` | payments.receive |
| POST | `/api/payments/payments/{id}/clear {treasuryAccountId?}` | IN: receive, OUT: pay |
| POST | `/api/payments/payments/{id}/bounce {reason}` | payments.cancel |
| GET | `/api/payments/open-items?partnerType=CUSTOMER\|SUPPLIER&partnerId=` | payments.view |
| GET | `/api/payments/statements/customers/{id}?from=&to=` · `/pdf?lang=` (same for `suppliers`) | payments.view |
| GET | `/api/payments/aging/customers?asOf=` · `/aging/suppliers?asOf=` | reports.finance |
| POST | `/api/sales/counter` — new optional fields `treasuryAccountId`, `instrumentNumber`, `instrumentBank`, `instrumentDueDate`, `drawerName` | sales.counter |

Changed answers: sales invoices (`GET /api/sales/documents/{id}`) and supplier invoices have `settlement {creditedTtc,
paid, remainingTtc, status}`; their list items have `paymentStatus` + `remainingTtc` (validated invoices only).
Import: customer and supplier files accept `Solde initial` and `Date solde initial` (templates updated).

New error codes: `NO_OPEN_CASH_SESSION` (409; 404 on `/current`), `CASH_SESSION_ALREADY_OPEN`, `CASH_SESSION_OPEN`,
`CASH_SESSION_CLOSED`, `ACCOUNT_BALANCE_NOT_ZERO`, `CURRENCY_MISMATCH`, `ALLOCATION_EXCEEDS_REMAINING`,
`ALLOCATION_EXCEEDS_PAYMENT`, `ALLOCATION_TARGET_INVALID`, `PAYMENT_NOT_COUNTING`, `INVALID_INSTRUMENT_STATUS`,
`NOT_AN_INSTRUMENT`, `OPENING_BALANCE_EXISTS`, `OPENING_BALANCE_BELOW_ALLOCATED`, `OPENING_BALANCE_ALLOCATED`; import
row codes `INVALID_DATE`, `OPENING_BALANCE_REQUIRED` and the two opening-balance codes. Reused: `NOT_DRAFT`,
`NOT_VALIDATED`, `NOT_CANCELLABLE`, `VALIDATION_ERROR`, `INVALID_REFERENCE`, `DEPOT_NOT_ACCESSIBLE`, `DUPLICATE_CODE`,
`NOT_FOUND`, `FORBIDDEN`.

## The rules, with the numbers of the tests

**Allocations** (product at 1000,00, 0 % TVA, so TTC = HT):
- I1 3 000,00 + I2 2 000,00. Cash payment 4 000,00 → I1 3 000 (**PAID**, 0 left) + I2 1 000 (**PARTIAL**, 1 000
  left). Balance 5 000 → **1 000,00**.
- 1 500 on I2 → **409 ALLOCATION_EXCEEDS_REMAINING** `{remaining: 1000.00, requested: 1500}`. A 500 payment allocating
  600 → **ALLOCATION_EXCEEDS_PAYMENT**. Another customer's invoice → `INVALID_REFERENCE` on `allocations[0].invoiceId`.
- The V10 trigger, tested as **erp_app**: one more allocation row (insert or update) on the fully allocated 4 000
  payment → `ALLOCATION_EXCEEDS_PAYMENT`. The remaining is unchanged.
- **Auto-allocate** (opening balance 500 dated day −100, I4 2 000 due −30, I3 1 000 due −5): transfer 2 700 → opening 500
  + I4 2 000 + I3 200 → I3 **800** left; bank 2 700; balance 3 500 − 2 700 = **800**.
- **Advance**: 1 500 with no invoice → balance **−1 500** (the customer has a credit). Later I5 1 000: auto → I5 PAID,
  500 still free. Unallocate → I5 UNPAID, 1 500 free again. Explicit 600 → 400 left on I5.
- **A draft is checked again at validation**: draft of 800 on I6 (1 000); meanwhile another payment pays 500 of I6 →
  validating the draft → `ALLOCATION_EXCEEDS_REMAINING {remaining: 500.00}`; it stays a draft, **no number burnt**.
- **Supplier**: invoice 2 000, transfer OUT 1 200 → `DC-…`, movement −1 200, invoice PARTIAL 800 left.

**Cheques** (invoice 5 000):
- Validated cheque (number + bank required) → IN_HAND, **no movement**, invoice **PAID at once**, balance 0.
- Clear before deposit → `INVALID_INSTRUMENT_STATUS`. Deposit on a cash box → refused. Deposit on the bank → DEPOSITED,
  bank still 0. Clear → **PAYMENT_IN +5 000** on the bank.
- Bounce "Provision insuffisante" → BOUNCED, reversal **−5 000** (it points to the clear movement), bank 0, invoice
  **UNPAID 5 000** again, balance **5 000**. Then: no second bounce, no cancel (`NOT_CANCELLABLE`), no allocation
  (`PAYMENT_NOT_COUNTING`). Changing a movement row is refused by the database (insert-only).
- Deposit of Q1 + Q2 + Q3 when Q3 was already deposited → refused as a whole; Q1 and Q2 stay IN_HAND.
- **Traites due in 10 days**: T3 (due −2, overdue) then T1 (due +5), never T2 (due +40). T1 leaves the list once
  cleared, T3 once bounced (in hand: no reversal, nothing had moved).

**Cancel**: cash 300 on I4 → with the session closed, cancel → `NO_OPEN_CASH_SESSION`, nothing changes; with a new
session → CANCELLED, reversal **−300 in the new session**, I4 owed again (balance 1 000). A cheque in hand cancelled:
no movement.

**Cash session** (product 100 HT + 19 % = 119,00, no stamp duty bracket):
- No session → counter sale **409 NO_OPEN_CASH_SESSION**: no invoice, stock still 100, no payment. Open with 1 000 → the
  first sale gets **FA-…-00001** (the refused one used no number).
- Sales 238,00 + 119,00, expense −50 "Carburant", other in +20 → report: PAYMENT_IN 2 / 357,00, EXPENSE 1 / −50,00,
  OTHER_IN 20,00, counter sales 2 / 357,00, expected so far **1 327,00**.
- Transfer caisse → banque 300: TRANSFER_OUT −300 (in the session) + TRANSFER_IN +300 (`transferCounterpartId` = the out
  leg). Box movements 238 + 119 − 50 + 20 − 300 = **27,00**; bank 300.
- Close counted 1 020 → expected **1 027,00**, difference **−7,00** (read from the database column). Closed again →
  `CASH_SESSION_CLOSED`. After closing: no cash sale, no expense, no transfer into the box.
- Archive: box with balance 27 → `ACCOUNT_BALANCE_NOT_ZERO`; with an open session → `CASH_SESSION_OPEN`; an empty CCP
  → archived, then unusable (`INVALID_REFERENCE`).

**Statement and aging** (one customer, days from today):

```
opening balance 1000 (−120)   I5 600 doc −150 due −120   I1 3000 doc −100 due −70   I2 2000 doc −50 due −40
I4 800 doc −15 due −15        I3 1500 doc −10 due +20    credit note 300 on I3 (−8)
P1 cash 1000 (−60) → opening  P2 cheque 2000 (−30) → I1, BOUNCED today   P3 transfer 500 (−5) → I2
P4 cash 400 (−3) advance      P5 cash 200 (−2) CANCELLED today
balance = 1000 + 7900 − 300 − (1000 + 500 + 400) = 6700,00
```
- Statement without dates: closing **6 700,00** = exposure balance **6 700,00** (exposure: opening 1 000, payments
  1 900).
- From day −60: opening 600 + 1 000 + 3 000 = **4 600**; then 3 600, 5 600, 3 600, 4 400, 5 900, 5 600, 5 100, 4 700, 4 500,
  bounce **6 500**, cancellation **6 700**; debit 6 500, credit 4 400.
- Aging today: not due **1 200** (I3 1 500 − 300), 0–30 **800**, 31–60 **1 500** (I2 − 500), 61–90 **3 000** (I1, the
  bounced cheque no longer counts), over 90 **600**; credits **400** (P4); balance **6 700**. At today + 30: 0 / 1 200 /
  800 / 1 500 / 3 600.
- Supplier: opening −200 + invoice 2 000 − payment 1 500 = **300**; aging: not due 500, credits 200, balance 300.

## How the counter sale pays across modules (PART 4)

```
sales.SalesCounterService (one @Transactional method)
  1. draft invoice + validateLocked (number FA-, stock out, totals)          ← sales
  2. if method != TERM: CounterSalePayments.record(invoice, customer, depot, date, TTC, how paid)
                         │  interface owned by SALES (package dz.erp.backend.sales)
                         ▼
     payments.payment.CounterSalePaymentRecorder implements it            ← payments
       CASH → the depot's cash box with an OPEN session (else 409 NO_OPEN_CASH_SESSION)
       CARD / TRANSFER → the given account, else the only active BANK / CCP
       CHEQUE → number + bank required; IN_HAND
       → payment IN draft + allocation to the invoice → validate (RC-, movement in the session)
  3. read the invoice back: settlement PAID
any exception in 2 → the whole transaction rolls back (no invoice, no stock move, no FA / RC number used)
```
**Why an interface and not an event**: payments already depends on sales (it reads invoices), so sales may not call a
payments class (cycle). A Spring Modulith event would keep the arrow right, but module listeners run AFTER the commit
in another transaction: a missing cash session could not cancel the sale any more. The interface keeps ONE
transaction and says clearly, in the sales code, that a counter sale needs a payment. Same trick as
`CustomerPaymentParts` (report 17) and, now, `sales.InvoicePayments`, `purchases.SupplierInvoicePayments` and
`masterdata.PartnerOpeningBalances` (the import writes opening balances through it). Pending item ticked in BLUEPRINT.

## PART 6 — tests

| Class | Tests | Proves |
|---|---|---|
| `payments.PaymentAllocationIntegrationTests` | 4 | partial payments over 2 invoices, UNPAID / PARTIAL / PAID (detail + list), over-allocation refused by the app (remaining, amount, wrong partner, duplicate) and by the trigger as erp_app; auto-allocate oldest first incl. opening balance, open items; advance then later allocation, unallocate, draft re-checked at validation (no number burnt), draft PUT / delete; supplier invoice status, payment OUT, method / account rules |
| `payments.InstrumentIntegrationTests` | 4 | cheque fields, deposit → clear → bounce (reversal, debt back, refusals), movements insert-only; deposit of several all or nothing; traite due list; cancel (closed session refused, reversal in the new session, cheque without movement) |
| `payments.CashSessionIntegrationTests` | 2 | account rules, NO_OPEN_CASH_SESSION rolls back the whole counter sale (no number burnt), open → 2 counter sales + expense + other → report → transfer → close with −7,00, after-close refusals, archive rules, history; counter CARD (one / two bank accounts), TRANSFER, CHEQUE (fields required), TERM (unpaid) |
| `payments.StatementAgingIntegrationTests` | 4 | statement running balance (table above) = exposure; aging buckets today and at +30; supplier statement + aging + AR PDF; receipt PDF FR / AR / bilingual, bounced receipt, draft, « Bon de décaissement », statement PDF FR / AR / bilingual, bad lang |
| `payments.OpeningBalanceIntegrationTests` | 2 | CRUD rules (one per partner, ≠ 0, not below allocated, not deleted when allocated); import: comma decimal, empty, negative, ISO date, Excel day number, no date = today, errors listed, commit with errors writes nothing, update keeps the date, 0 removes, below allocated refuses the WHOLE file, suppliers too, templates (and they still import cleanly) |
| `payments.PaymentAccessIntegrationTests` | 2 | Caissier: session + receive + expense of his box, never OUT / transfer / cancel / treasury.view / aging; Commercial: receive, no session, no OUT; Magasinier: nothing; cashier limited to PRIN: D2 cash box invisible / 404 / DEPOT_NOT_ACCESSIBLE; second company of the tenant: 9 calls → 404, empty lists, company-1 customer / box → INVALID_REFERENCE |
| changed | — | `PrintingIntegrationTests` (DA / دج), the 4 classes that make counter sales now open a cash session (and a bank account for the card sale), `EndpointPermissionTests` (now also `/api/payments` and `/api/treasury`, > 120 endpoints), `DocumentTestBase` (cash box / session / bank helpers), `PdfDoc.hasArabicAmount`, `SalesTestBase` made public |

Problems met and fixed during the work: SQL built as `MOVEMENT_SELECT + """WHERE …"""` lost the space (a Java text
block strips the indentation) → `payment_idWHERE` → explicit `" "` everywhere; tests sharing one bank account saw
each other's money → one account per test.

## Things noticed but NOT fixed

1. **The counter screen (frontend) needs work before use**: a CASH sale now needs an open cash session, and there is no
   cash-session screen yet; CHEQUE needs number + bank; CARD / TRANSFER need exactly one active bank account (or an
   account in the request). Today's counter screen will get these errors. The new error codes have no FR / AR texts yet.
2. **The opening amount of a session is not a movement**, and the closing difference is not posted: the cash box
   "balance" (sum of movements) is not the cash really in the box, and archiving a cash box needs that sum at 0. An
   adjustment movement at closing (and at opening) would fix it; to decide with the accountant.
3. Pending hardening still open: reversal rows keeping the original's kind / source, transfer legs checked by a trigger
   (TRANSFER_OUT / TRANSFER_IN, opposite amounts, different accounts). The application writes them correctly.
4. No refunds: an OUT payment to a customer (giving back an advance) or IN from a supplier is not possible.
5. A payment has no partner snapshot: the receipt prints the current customer / supplier name and NIF.
6. Payments are not limited by depot (they have no depot); only cash boxes are.
7. A credit note is limited by the invoice TTC, not by what remains after payments: an already paid invoice can get a
   negative remaining (shown as "credits" in the aging).
8. The counter sale for a chosen customer with a credit limit is still credit-checked before its payment is recorded
   (the confirmation is still asked, report 19).
9. A cash box can go below 0 (expenses, transfers out): not checked.
10. Expenses / other movements / transfers can't be reversed through the API yet.
11. Aging `asOf` only moves the buckets: the amounts are today's (a payment made after `asOf` is counted).
12. Payment numbers use the cash box's depot series when it has one; bank payments use the company series.
13. `reports/` is in `.gitignore`: this report and `sample-statement.pdf` are not in git (as before).

## Files changed, in simple words

- **V16** `payment_instrument_dates.sql`: when a cheque / traite was deposited and cleared.
- **shared** `totals/InvoiceSettlement`: the one rule "remaining = TTC − credit notes − payments" + UNPAID / PARTIAL /
  PAID. `web/ApiExceptionHandler`: clean codes when the database's unique indexes refuse (double "open", two opening
  balances).
- **sales** `SalesReceivables` (invoices for payments, locks, statement lines), `InvoicePayments` and
  `CounterSalePayments` (interfaces payments implements), `document/SalesSettlements` + `SalesReadService` + `SalesDto`
  (paid status), `SalesCounterService` (records the payment).
- **purchases** `PurchasePayables`, `SupplierInvoicePayments`, `PurchaseReadService` / `PurchaseDto` (paid status).
- **masterdata** `PartnerOpeningBalances` (interface for the import), `CustomerDirectory` / `SupplierDirectory` (look up
  several at once), importer: two new columns, a date reader (`RowChecker.date`), templates.
- **printing** `PrintLabels.currency` (DA / دج), `PrintReceipt`, `PrintStatement`, `ReceiptView`, `StatementView`,
  `DocumentPrinter.receipt / statement`, `LegalMentions` (TRAITE, the receipt sentences), templates `receipt.html`,
  `statement.html`, a few CSS rules.
- **payments** `treasury/*` (accounts, the ledger = only writer of treasury_movement, movements, cash sessions),
  `opening/*` (opening balances), `payment/*` (payments, allocations, cheques, reads, PDF, the counter recorder, the
  invoice paid totals), `statement/*` (statements, aging).
- **BLUEPRINT**: pending item ticked, "Payments rules" table in Group 6, new Arabic texts in the native-speaker review.

## In simple words: how a customer's balance is computed, and why it is never stored

The balance is **recalculated every time it is asked**, from the documents themselves:

```
balance = opening balance + validated invoices − validated credit notes − payments that count
          (a payment counts while it is VALIDATED and its cheque / traite has not bounced)
```

Nothing like `customer.balance` exists in the database. Why?
- **It can never be wrong.** A stored balance must be updated at every invoice, credit note, payment, cancel, bounce…
  Forget one place (or crash in the middle) and it is wrong for ever. A computed balance is always the sum of what is
  really there.
- **Corrections are automatic.** When a cheque bounces we only change its status: it stops "counting", so the debt
  comes back by itself; the invoice goes back to UNPAID by itself; the statement shows an "Impayé" line by itself.
- **Everyone sees the same number.** The credit-limit check, the side panel of the sales screen, the statement and the
  aging all read the same rows with the same formula (the tests prove statement = exposure = aging = 6 700,00).
- **History stays true.** Validated documents and money movements are never changed, only cancelled or reversed, so a
  statement for any past period can always be rebuilt.

The price is a few SQL sums each time — tiny for a wholesaler's volume, and the indexes on customer / payment are there.

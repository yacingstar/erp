-- ============ GROUP 6: PAYMENTS & TREASURY ============
-- Payments received from customers / paid to suppliers, their allocation to invoices, treasury accounts
-- (cash boxes, bank, CCP), the treasury ledger (treasury_movement, insert-only) and cash sessions.
-- Same conventions as V2/V3/V4/V6/V7:
--   * every table belongs to ONE company, UNIQUE (company_id, id) is the target of composite FKs;
--   * (tenant_id, company_id) -> company and (tenant_id, user) -> app_user block cross-tenant links;
--   * (company_id, x_id) -> x (company_id, id) blocks cross-company links.
-- No balance is stored: customer/supplier debt, invoice remaining and treasury balances are always
-- computed from these rows (formulas in BLUEPRINT.md, Group 6).

-- ---------- treasury_account ----------
CREATE TABLE treasury_account (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id       BIGINT  NOT NULL REFERENCES tenant(id),
    company_id      BIGINT  NOT NULL REFERENCES company(id),
    code            TEXT    NOT NULL,                               -- 'CAISSE-BLI', 'BNA-01'
    name            TEXT    NOT NULL,                               -- 'Caisse dépôt Blida'
    kind            TEXT    NOT NULL,                               -- CASH / BANK / CCP
    depot_id        BIGINT,                                         -- the depot of a cash box, usually NULL for BANK/CCP
    bank_name       TEXT,
    account_number  TEXT,                                           -- RIB / CCP number
    currency        CHAR(3) NOT NULL DEFAULT 'DZD',
    active          BOOLEAN NOT NULL DEFAULT TRUE,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by      BIGINT,
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by      BIGINT,
    CONSTRAINT treasury_account_company_id_id_uq UNIQUE (company_id, id),
    CONSTRAINT treasury_account_company_code_uq UNIQUE (company_id, code),
    -- foreign keys
    CONSTRAINT treasury_account_tenant_company_fk
        FOREIGN KEY (tenant_id, company_id)       REFERENCES company (tenant_id, id),
    CONSTRAINT treasury_account_company_depot_fk
        FOREIGN KEY (company_id, depot_id)        REFERENCES depot (company_id, id),
    -- value checks
    CONSTRAINT treasury_account_kind_ck
        CHECK (kind IN ('CASH', 'BANK', 'CCP')),
    CONSTRAINT treasury_account_currency_ck
        CHECK (currency ~ '^[A-Z]{3}$')
);
CREATE INDEX treasury_account_tenant_idx ON treasury_account (tenant_id);
COMMENT ON TABLE treasury_account IS
    'Where money is kept: a cash box (CASH), a bank account (BANK) or a postal account (CCP). '
    'Master data: archived with active = FALSE, never deleted. '
    'Its balance is never stored: it is the sum of its treasury_movement rows.';
COMMENT ON COLUMN treasury_account.depot_id IS
    'A CASH account normally belongs to a depot (the cash box of that depot); BANK and CCP accounts usually '
    'do not (NULL). Not enforced by the database.';
COMMENT ON COLUMN treasury_account.currency IS
    'Currency of the account; all its movements and cash sessions are in this currency.';

-- ---------- opening_balance ----------
CREATE TABLE opening_balance (
    id            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id     BIGINT  NOT NULL REFERENCES tenant(id),
    company_id    BIGINT  NOT NULL REFERENCES company(id),
    customer_id   BIGINT,
    supplier_id   BIGINT,
    balance_date  DATE    NOT NULL,
    amount        NUMERIC(18,2) NOT NULL,
    currency      CHAR(3) NOT NULL DEFAULT 'DZD',
    notes         TEXT,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by    BIGINT,
    updated_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by    BIGINT,
    CONSTRAINT opening_balance_company_id_id_uq UNIQUE (company_id, id),
    -- foreign keys
    CONSTRAINT opening_balance_tenant_company_fk
        FOREIGN KEY (tenant_id, company_id)       REFERENCES company (tenant_id, id),
    CONSTRAINT opening_balance_company_customer_fk
        FOREIGN KEY (company_id, customer_id)     REFERENCES customer (company_id, id),
    CONSTRAINT opening_balance_company_supplier_fk
        FOREIGN KEY (company_id, supplier_id)     REFERENCES supplier (company_id, id),
    -- value checks
    CONSTRAINT opening_balance_amount_ck
        CHECK (amount <> 0),
    CONSTRAINT opening_balance_currency_ck
        CHECK (currency ~ '^[A-Z]{3}$'),
    -- business rules
    CONSTRAINT opening_balance_one_partner_ck
        CHECK (num_nonnulls(customer_id, supplier_id) = 1)
);
CREATE INDEX opening_balance_tenant_idx ON opening_balance (tenant_id);
CREATE UNIQUE INDEX opening_balance_company_customer_uq ON opening_balance (company_id, customer_id)
    WHERE customer_id IS NOT NULL;               -- one opening balance per customer
CREATE UNIQUE INDEX opening_balance_company_supplier_uq ON opening_balance (company_id, supplier_id)
    WHERE supplier_id IS NOT NULL;               -- one opening balance per supplier
COMMENT ON TABLE opening_balance IS
    'Opening balance (solde initial) of a customer or a supplier when the company starts using the ERP: '
    'the debt that existed before, without its old invoices. Payments can be allocated to it like to an invoice.';
COMMENT ON COLUMN opening_balance.amount IS
    'Positive = at balance_date the customer owes us this amount (or we owe it to the supplier). '
    'Negative = the opposite (credit in favour of the partner).';

-- ---------- payment ----------
CREATE TABLE payment (
    id                   BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id            BIGINT  NOT NULL REFERENCES tenant(id),
    company_id           BIGINT  NOT NULL REFERENCES company(id),
    direction            TEXT    NOT NULL,                          -- IN (we receive) / OUT (we pay)
    customer_id          BIGINT,
    supplier_id          BIGINT,
    number               TEXT,                                      -- assigned at validation (gapless)
    status               TEXT    NOT NULL DEFAULT 'DRAFT',
    payment_date         DATE    NOT NULL DEFAULT CURRENT_DATE,
    method               TEXT    NOT NULL,                          -- CASH / CHEQUE / TRAITE / TRANSFER / CARD
    amount               NUMERIC(18,2) NOT NULL,
    currency             CHAR(3) NOT NULL DEFAULT 'DZD',
    treasury_account_id  BIGINT,                                    -- where the money is (or will be)
    -- cheque / traite (effet de commerce) details
    instrument_number    TEXT,                                      -- cheque or traite number
    instrument_bank      TEXT,                                      -- bank of the cheque / traite
    instrument_due_date  DATE,                                      -- échéance (mainly for traites)
    drawer_name          TEXT,                                      -- tireur: who signed the cheque / traite
    instrument_status    TEXT,                                      -- IN_HAND / DEPOSITED / CLEARED / BOUNCED
    bounced_at           TIMESTAMPTZ,
    bounce_reason        TEXT,
    -- life cycle
    validated_at         TIMESTAMPTZ,
    validated_by         BIGINT,
    cancelled_at         TIMESTAMPTZ,
    cancelled_by         BIGINT,
    cancel_reason        TEXT,
    notes                TEXT,
    created_at           TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by           BIGINT,
    updated_at           TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by           BIGINT,
    CONSTRAINT payment_company_id_id_uq UNIQUE (company_id, id),
    -- foreign keys
    CONSTRAINT payment_tenant_company_fk
        FOREIGN KEY (tenant_id, company_id)            REFERENCES company (tenant_id, id),
    CONSTRAINT payment_company_customer_fk
        FOREIGN KEY (company_id, customer_id)          REFERENCES customer (company_id, id),
    CONSTRAINT payment_company_supplier_fk
        FOREIGN KEY (company_id, supplier_id)          REFERENCES supplier (company_id, id),
    CONSTRAINT payment_company_treasury_account_fk
        FOREIGN KEY (company_id, treasury_account_id)  REFERENCES treasury_account (company_id, id),
    CONSTRAINT payment_tenant_validated_by_fk
        FOREIGN KEY (tenant_id, validated_by)          REFERENCES app_user (tenant_id, id),
    CONSTRAINT payment_tenant_cancelled_by_fk
        FOREIGN KEY (tenant_id, cancelled_by)          REFERENCES app_user (tenant_id, id),
    -- value checks
    CONSTRAINT payment_direction_ck
        CHECK (direction IN ('IN', 'OUT')),
    CONSTRAINT payment_status_ck
        CHECK (status IN ('DRAFT', 'VALIDATED', 'CANCELLED')),
    CONSTRAINT payment_method_ck
        CHECK (method IN ('CASH', 'CHEQUE', 'TRAITE', 'TRANSFER', 'CARD')),
    CONSTRAINT payment_amount_ck
        CHECK (amount > 0),
    CONSTRAINT payment_currency_ck
        CHECK (currency ~ '^[A-Z]{3}$'),
    CONSTRAINT payment_instrument_status_ck
        CHECK (instrument_status IN ('IN_HAND', 'DEPOSITED', 'CLEARED', 'BOUNCED')),
    -- business rules
    CONSTRAINT payment_one_partner_ck
        CHECK (num_nonnulls(customer_id, supplier_id) = 1),
    CONSTRAINT payment_number_required_ck
        CHECK (status = 'DRAFT' OR number IS NOT NULL),
    CONSTRAINT payment_validated_at_required_ck
        CHECK (status <> 'VALIDATED' OR validated_at IS NOT NULL),
    CONSTRAINT payment_cancel_info_required_ck
        CHECK (status <> 'CANCELLED' OR (cancelled_at IS NOT NULL AND cancel_reason IS NOT NULL)),
    -- cash / transfer / card go straight to an account; cheques / traites reach the bank only when cleared
    CONSTRAINT payment_treasury_account_required_ck
        CHECK (method IN ('CHEQUE', 'TRAITE') OR status = 'DRAFT' OR treasury_account_id IS NOT NULL),
    -- a cheque / traite always has an instrument status; other methods never have one
    CONSTRAINT payment_instrument_status_required_ck
        CHECK ((method IN ('CHEQUE', 'TRAITE')) = (instrument_status IS NOT NULL)),
    CONSTRAINT payment_instrument_number_required_ck
        CHECK (status <> 'VALIDATED' OR method NOT IN ('CHEQUE', 'TRAITE') OR instrument_number IS NOT NULL),
    CONSTRAINT payment_bounce_info_required_ck
        CHECK (instrument_status IS DISTINCT FROM 'BOUNCED'
               OR (bounced_at IS NOT NULL AND bounce_reason IS NOT NULL))
);
CREATE INDEX payment_tenant_idx ON payment (tenant_id);
CREATE UNIQUE INDEX payment_company_number_uq ON payment (company_id, number)
    WHERE number IS NOT NULL;                    -- legal number unique per company
CREATE INDEX payment_company_customer_date_idx ON payment (company_id, customer_id, payment_date);
CREATE INDEX payment_company_supplier_date_idx ON payment (company_id, supplier_id, payment_date);
CREATE INDEX payment_company_portfolio_idx ON payment (company_id, instrument_status, instrument_due_date)
    WHERE method IN ('CHEQUE', 'TRAITE');        -- cheque / traite portfolio lists (in hand, due soon...)
COMMENT ON TABLE payment IS
    'Money received from a customer (direction IN) or paid to a supplier (direction OUT), for exactly one '
    'partner. A payment reduces the debt as soon as it is VALIDATED, also for a cheque or traite still in hand. '
    'A BOUNCED or CANCELLED payment no longer counts: the debt comes back by computation, no stored balance changes. '
    'Life cycle DRAFT -> VALIDATED -> CANCELLED (reason required); only drafts can be deleted.';
COMMENT ON COLUMN payment.treasury_account_id IS
    'CASH / TRANSFER / CARD: the account the money goes to (or comes from), required once validated. '
    'CHEQUE / TRAITE: the bank account it is deposited on; the money reaches that account only when '
    'instrument_status becomes CLEARED (a PAYMENT_IN / PAYMENT_OUT treasury_movement is created then).';
COMMENT ON COLUMN payment.instrument_status IS
    'Only for CHEQUE / TRAITE: IN_HAND (in our portfolio) -> DEPOSITED (given to the bank) -> CLEARED (money '
    'received) or BOUNCED (impayé / rejeté, bounced_at and bounce_reason required). NULL for other methods.';
COMMENT ON COLUMN payment.amount IS
    'Always positive; direction says whether money comes in or goes out. The part not allocated to invoices '
    '(payment_allocation) is an advance of the partner.';

-- ---------- payment_allocation ----------
CREATE TABLE payment_allocation (
    id                    BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id             BIGINT  NOT NULL REFERENCES tenant(id),
    company_id            BIGINT  NOT NULL REFERENCES company(id),
    payment_id            BIGINT  NOT NULL,
    -- target: exactly one of these
    sales_document_id     BIGINT,
    purchase_document_id  BIGINT,
    opening_balance_id    BIGINT,
    amount                NUMERIC(18,2) NOT NULL,
    created_at            TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by            BIGINT,
    updated_at            TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by            BIGINT,
    CONSTRAINT payment_allocation_company_id_id_uq UNIQUE (company_id, id),
    -- foreign keys
    CONSTRAINT payment_allocation_tenant_company_fk
        FOREIGN KEY (tenant_id, company_id)             REFERENCES company (tenant_id, id),
    CONSTRAINT payment_allocation_company_payment_fk
        FOREIGN KEY (company_id, payment_id)            REFERENCES payment (company_id, id),
    CONSTRAINT payment_allocation_company_sales_document_fk
        FOREIGN KEY (company_id, sales_document_id)     REFERENCES sales_document (company_id, id),
    CONSTRAINT payment_allocation_company_purchase_document_fk
        FOREIGN KEY (company_id, purchase_document_id)  REFERENCES purchase_document (company_id, id),
    CONSTRAINT payment_allocation_company_opening_balance_fk
        FOREIGN KEY (company_id, opening_balance_id)    REFERENCES opening_balance (company_id, id),
    -- value checks
    CONSTRAINT payment_allocation_amount_ck
        CHECK (amount > 0),
    -- business rules
    CONSTRAINT payment_allocation_one_target_ck
        CHECK (num_nonnulls(sales_document_id, purchase_document_id, opening_balance_id) = 1)
);
CREATE INDEX payment_allocation_tenant_idx ON payment_allocation (tenant_id);
CREATE INDEX payment_allocation_payment_idx ON payment_allocation (payment_id);   -- allocations of a payment
-- one allocation per payment + target; the target comes first so "allocations of an invoice" uses the same index
CREATE UNIQUE INDEX payment_allocation_sales_document_payment_uq
    ON payment_allocation (sales_document_id, payment_id)
    WHERE sales_document_id IS NOT NULL;
CREATE UNIQUE INDEX payment_allocation_purchase_document_payment_uq
    ON payment_allocation (purchase_document_id, payment_id)
    WHERE purchase_document_id IS NOT NULL;
CREATE UNIQUE INDEX payment_allocation_opening_balance_payment_uq
    ON payment_allocation (opening_balance_id, payment_id)
    WHERE opening_balance_id IS NOT NULL;
COMMENT ON TABLE payment_allocation IS
    'Splits a payment over the invoices (or the opening balance) it pays: one payment can pay several invoices, '
    'and an invoice can be paid by several payments. The application checks that the target is a validated '
    'INVOICE of the same partner (sales for a customer, purchase for a supplier) and that the allocations never '
    'exceed the payment amount or the invoice remaining. The unallocated part of a payment is an advance.';

-- ---------- treasury_movement (ledger, insert-only) ----------
CREATE TABLE treasury_movement (
    id                       BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id                BIGINT  NOT NULL REFERENCES tenant(id),
    company_id               BIGINT  NOT NULL REFERENCES company(id),
    treasury_account_id      BIGINT  NOT NULL,
    movement_date            TIMESTAMPTZ NOT NULL DEFAULT now(),
    kind                     TEXT    NOT NULL,
    amount                   NUMERIC(18,2) NOT NULL,                -- signed: + money in, - money out
    payment_id               BIGINT,                                -- set for PAYMENT_IN / PAYMENT_OUT
    label                    TEXT,                                  -- free text ('Versement banque', 'Loyer'...)
    reversal_of_movement_id  BIGINT,                                -- set on a correction row
    created_at               TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by               BIGINT,
    CONSTRAINT treasury_movement_company_id_id_uq UNIQUE (company_id, id),
    CONSTRAINT treasury_movement_reversal_of_movement_uq UNIQUE (reversal_of_movement_id),   -- reversed at most once
    -- foreign keys
    CONSTRAINT treasury_movement_tenant_company_fk
        FOREIGN KEY (tenant_id, company_id)                REFERENCES company (tenant_id, id),
    CONSTRAINT treasury_movement_company_treasury_account_fk
        FOREIGN KEY (company_id, treasury_account_id)      REFERENCES treasury_account (company_id, id),
    CONSTRAINT treasury_movement_company_payment_fk
        FOREIGN KEY (company_id, payment_id)               REFERENCES payment (company_id, id),
    CONSTRAINT treasury_movement_company_reversal_of_fk
        FOREIGN KEY (company_id, reversal_of_movement_id)  REFERENCES treasury_movement (company_id, id),
    -- value checks
    CONSTRAINT treasury_movement_kind_ck
        CHECK (kind IN ('PAYMENT_IN', 'PAYMENT_OUT', 'TRANSFER_IN', 'TRANSFER_OUT', 'EXPENSE',
                        'OTHER_IN', 'OTHER_OUT')),
    CONSTRAINT treasury_movement_amount_ck
        CHECK (amount <> 0),
    -- business rules
    CONSTRAINT treasury_movement_reversal_not_self_ck
        CHECK (reversal_of_movement_id IS NULL OR reversal_of_movement_id <> id),
    CONSTRAINT treasury_movement_sign_ck
        CHECK (reversal_of_movement_id IS NOT NULL                      -- a reversal has the opposite sign
               OR (kind IN ('PAYMENT_IN', 'TRANSFER_IN', 'OTHER_IN') AND amount > 0)
               OR (kind IN ('PAYMENT_OUT', 'TRANSFER_OUT', 'EXPENSE', 'OTHER_OUT') AND amount < 0)),
    CONSTRAINT treasury_movement_payment_required_ck
        CHECK (kind NOT IN ('PAYMENT_IN', 'PAYMENT_OUT') OR payment_id IS NOT NULL)
);
CREATE INDEX treasury_movement_tenant_idx ON treasury_movement (tenant_id);
CREATE INDEX treasury_movement_company_account_date_idx
    ON treasury_movement (company_id, treasury_account_id, movement_date);
CREATE INDEX treasury_movement_payment_idx ON treasury_movement (payment_id)
    WHERE payment_id IS NOT NULL;                -- movements of a payment (to reverse them)
COMMENT ON TABLE treasury_movement IS
    'Treasury ledger: one row per amount that enters or leaves a treasury account. Insert-only (a trigger blocks '
    'UPDATE and DELETE): a mistake is corrected by a reversal row (reversal_of_movement_id), never by changing a row. '
    'Only created_at/created_by, no updated_* columns. The balance of an account = SUM(amount) of its movements.';
COMMENT ON COLUMN treasury_movement.amount IS
    'Signed amount in the account currency: positive for *_IN kinds, negative for *_OUT kinds and EXPENSE '
    '(a reversal row has the opposite sign of the movement it reverses).';
COMMENT ON COLUMN treasury_movement.kind IS
    'PAYMENT_IN / PAYMENT_OUT: money of a payment (cash/transfer/card at validation, cheque/traite when CLEARED). '
    'TRANSFER_IN / TRANSFER_OUT: money moved between two of our accounts (e.g. cash box -> bank), one row on each. '
    'EXPENSE: an expense paid from the account. OTHER_IN / OTHER_OUT: anything else.';
COMMENT ON COLUMN treasury_movement.reversal_of_movement_id IS
    'Set on a correction row: the movement it cancels. A movement can be reversed only once.';

-- ---------- cash_session ----------
CREATE TABLE cash_session (
    id                   BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id            BIGINT  NOT NULL REFERENCES tenant(id),
    company_id           BIGINT  NOT NULL REFERENCES company(id),
    treasury_account_id  BIGINT  NOT NULL,
    status               TEXT    NOT NULL DEFAULT 'OPEN',
    opened_at            TIMESTAMPTZ NOT NULL DEFAULT now(),
    opened_by            BIGINT,
    opening_amount       NUMERIC(18,2) NOT NULL DEFAULT 0,          -- cash in the box when the session opens
    closed_at            TIMESTAMPTZ,
    closed_by            BIGINT,
    expected_amount      NUMERIC(18,2),                             -- what the system says should be in the box
    counted_amount       NUMERIC(18,2),                             -- what the cashier really counted
    difference           NUMERIC(18,2) GENERATED ALWAYS AS (counted_amount - expected_amount) STORED,
    created_at           TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by           BIGINT,
    updated_at           TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by           BIGINT,
    CONSTRAINT cash_session_company_id_id_uq UNIQUE (company_id, id),
    -- foreign keys
    CONSTRAINT cash_session_tenant_company_fk
        FOREIGN KEY (tenant_id, company_id)            REFERENCES company (tenant_id, id),
    CONSTRAINT cash_session_company_treasury_account_fk
        FOREIGN KEY (company_id, treasury_account_id)  REFERENCES treasury_account (company_id, id),
    CONSTRAINT cash_session_tenant_opened_by_fk
        FOREIGN KEY (tenant_id, opened_by)             REFERENCES app_user (tenant_id, id),
    CONSTRAINT cash_session_tenant_closed_by_fk
        FOREIGN KEY (tenant_id, closed_by)             REFERENCES app_user (tenant_id, id),
    -- value checks
    CONSTRAINT cash_session_status_ck
        CHECK (status IN ('OPEN', 'CLOSED')),
    CONSTRAINT cash_session_opening_amount_ck
        CHECK (opening_amount >= 0),
    CONSTRAINT cash_session_counted_amount_ck
        CHECK (counted_amount >= 0),
    -- business rules
    CONSTRAINT cash_session_close_info_required_ck
        CHECK (status <> 'CLOSED'
               OR (closed_at IS NOT NULL AND expected_amount IS NOT NULL AND counted_amount IS NOT NULL))
);
CREATE INDEX cash_session_tenant_idx ON cash_session (tenant_id);
CREATE UNIQUE INDEX cash_session_account_open_uq ON cash_session (treasury_account_id)
    WHERE status = 'OPEN';                       -- at most one open session per cash box
COMMENT ON TABLE cash_session IS
    'A cashier''s session on a cash box (a CASH treasury account, application rule): opened with the cash found '
    'in the box, closed with the amount counted. Amounts are in the account currency.';
COMMENT ON COLUMN cash_session.expected_amount IS
    'Frozen at closing by the application: opening_amount + the account''s treasury movements during the session.';
COMMENT ON COLUMN cash_session.difference IS
    'Computed by the database (counted_amount - expected_amount), never written by the application. '
    '< 0 = cash missing, > 0 = cash in excess.';

-- ============ TRIGGERS ============

-- ---------- treasury_movement is insert-only ----------
-- Fires before any UPDATE or DELETE of a treasury_movement row and aborts it. The ledger is history: a wrong
-- movement is corrected by inserting a reversal row, so account balances and the history always stay consistent.
CREATE FUNCTION treasury_movement_insert_only() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'treasury_movement is insert-only: correct with a reversal movement';
END;
$$;

CREATE TRIGGER treasury_movement_insert_only
    BEFORE UPDATE OR DELETE ON treasury_movement
    FOR EACH ROW EXECUTE FUNCTION treasury_movement_insert_only();

-- ============ ROW-LEVEL SECURITY ============
-- Same policy as V1/V2/V4/V6/V7: no tenant set → no rows visible
DO $$
DECLARE t TEXT;
BEGIN
    FOREACH t IN ARRAY ARRAY['treasury_account', 'opening_balance', 'payment', 'payment_allocation',
                             'treasury_movement', 'cash_session'] LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY tenant_isolation ON %I
            USING (tenant_id = current_setting(''app.tenant_id'', true)::bigint)
            WITH CHECK (tenant_id = current_setting(''app.tenant_id'', true)::bigint)', t);
    END LOOP;
END $$;

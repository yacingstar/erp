-- ============ REPORT INDEXES (prompt 23: dashboard, reports, accountant exports) ============
-- V1..V18 are already applied and are not edited. Indexes only: no table, no column, no function, no grant (the
-- existing RLS policies and table grants cover everything). Every report query of prompt 23 filters by the current
-- company AND a period; the indexes below give each of them a direct way in (checked with EXPLAIN on a 50 000-line
-- dataset, report 23). Each one is described next to it.

-- 1. Sales reports, sales journal, TVA collected, annual customer statement, dashboard sales tiles / chart / top 5:
--    "validated invoices and credit notes of company C between two dates". The existing (company_id, doc_date) index
--    also holds every draft, proforma, BL and cancelled document; this partial one holds only the rows those reports
--    read, already in date order.
CREATE INDEX sales_document_report_idx ON sales_document (company_id, doc_date)
    WHERE status = 'VALIDATED' AND doc_type IN ('INVOICE', 'CREDIT_NOTE');

-- 2. Same for purchases: purchase report, purchase journal, TVA deductible.
CREATE INDEX purchase_document_report_idx ON purchase_document (company_id, doc_date)
    WHERE status = 'VALIDATED' AND doc_type IN ('INVOICE', 'CREDIT_NOTE');

-- 3. Stock movements report: "moves of company C in a period", every product and depot. The existing stock_move
--    indexes start with product_id or depot_id after company_id, so a period alone could not use them.
CREATE INDEX stock_move_company_date_idx ON stock_move (company_id, move_date);

-- 4. Payments journal (encaissements / décaissements): "validated payments of company C in a period". The existing
--    payment indexes start with customer_id / supplier_id after company_id.
CREATE INDEX payment_company_date_idx ON payment (company_id, payment_date)
    WHERE status = 'VALIDATED';

-- 5. Cash journal: the sessions of ONE cash box opened / closed in a period (cash_session had only its tenant index
--    and the "one OPEN session per account" unique index).
CREATE INDEX cash_session_company_account_opened_idx ON cash_session (company_id, treasury_account_id, opened_at);

-- 6. Dashboard tile "lots expiring in the next 30 days": lots of company C by expiry date, every product (the
--    existing index is (company_id, product_id, expiry_date): one product at a time).
CREATE INDEX stock_lot_company_expiry_idx ON stock_lot (company_id, expiry_date)
    WHERE expiry_date IS NOT NULL;

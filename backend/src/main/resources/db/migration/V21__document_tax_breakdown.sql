-- ============ STORED TVA BREAKDOWN PER RATE (hardening sweep, prompt 24) ============
-- Until now the documents stored only total_tva; the TVA per rate (base HT after the global discount, TVA) was
-- recomputed every time a PDF, a journal or the TVA summary needed it (report 23 remark 2). It is now STORED, once,
-- at validation, from the shared calculator (shared.totals.DocumentTotals): one row per document and TVA rate.
--   sales_document_tax     (document_id -> sales_document)
--   purchase_document_tax  (document_id -> purchase_document)
-- Written by the application in the validating transaction (sales.document.SalesTaxes,
-- purchases.document.PurchaseTaxes); never changed afterwards (a validated document is never edited), so erp_app gets
-- SELECT + INSERT only. A draft has no rows (its breakdown follows the lines and is computed for the screen).
--
-- Back-fill: every document already validated (or cancelled, so once validated) gets its rows here, with THE SAME
-- rule as DocumentTotals (BLUEPRINT Group 3 "Precisions"):
--   per rate: sum of the line totals HT of that rate (lines are stored with their line_total_ht and tax_rate_pct)
--   global discount amount (stored on the header) spread over the rates in proportion to those sums, to the cent,
--     "largest remainder" (shared.totals.Allocation): share = amount x sum / subtotal cut down to the cent (computed
--     with 10 decimals cut down, like the Java code), the missing cents go one by one to the largest cut-off
--     remainders (ties: the larger sum, then the smaller rate = the first one in Java's ascending rate order)
--   base HT = sum - share;   TVA = round(base x rate / 100, 2) HALF_UP (PostgreSQL round() on numeric = HALF_UP
--     for the positive values here), 0 when the document charged no TVA:
--     sales: customer TVA-exempt, customer IFU or company IFU (the snapshots copied at validation);
--     purchases: never 0 by rule (the supplier's TVA is on its bill, BLUEPRINT Group 4)
-- So Σ base = total_ht and Σ TVA = total_tva of every document (checked by SalesTaxBreakdownTests).
-- Runs as the OWNER role (Flyway). V1..V20 are not edited.

-- ---------- sales_document_tax ----------
CREATE TABLE sales_document_tax (
    id            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id     BIGINT  NOT NULL REFERENCES tenant(id),
    company_id    BIGINT  NOT NULL REFERENCES company(id),
    document_id   BIGINT  NOT NULL,
    tax_rate_pct  NUMERIC(5,2)  NOT NULL,                           -- 19.00, 9.00, 0.00
    base_ht       NUMERIC(18,2) NOT NULL,                           -- HT base of the rate after the global discount
    tva           NUMERIC(18,2) NOT NULL,                           -- TVA of the rate (0 when the document has no TVA)
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by    BIGINT,
    updated_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by    BIGINT,
    CONSTRAINT sales_document_tax_company_id_id_uq UNIQUE (company_id, id),
    CONSTRAINT sales_document_tax_document_rate_uq UNIQUE (document_id, tax_rate_pct),
    CONSTRAINT sales_document_tax_tenant_company_fk
        FOREIGN KEY (tenant_id, company_id)    REFERENCES company (tenant_id, id),
    CONSTRAINT sales_document_tax_company_document_fk
        FOREIGN KEY (company_id, document_id)  REFERENCES sales_document (company_id, id),
    CONSTRAINT sales_document_tax_tenant_created_by_fk
        FOREIGN KEY (tenant_id, created_by)    REFERENCES app_user (tenant_id, id),
    CONSTRAINT sales_document_tax_rate_ck      CHECK (tax_rate_pct >= 0 AND tax_rate_pct <= 100),
    CONSTRAINT sales_document_tax_base_ck      CHECK (base_ht >= 0),
    CONSTRAINT sales_document_tax_tva_ck       CHECK (tva >= 0)
);
CREATE INDEX sales_document_tax_tenant_idx ON sales_document_tax (tenant_id);
COMMENT ON TABLE sales_document_tax IS
    'TVA breakdown of a validated sales document, one row per TVA rate: HT base after the global discount and TVA, '
    'computed once at validation by shared.totals.DocumentTotals (V21; older documents back-filled with the same '
    'rule). Σ base_ht = total_ht, Σ tva = total_tva. Read by the PDFs, the journals and the TVA summary. '
    'Never changed (SELECT + INSERT only for erp_app).';

-- ---------- purchase_document_tax ----------
CREATE TABLE purchase_document_tax (
    id            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id     BIGINT  NOT NULL REFERENCES tenant(id),
    company_id    BIGINT  NOT NULL REFERENCES company(id),
    document_id   BIGINT  NOT NULL,
    tax_rate_pct  NUMERIC(5,2)  NOT NULL,
    base_ht       NUMERIC(18,2) NOT NULL,
    tva           NUMERIC(18,2) NOT NULL,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by    BIGINT,
    updated_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by    BIGINT,
    CONSTRAINT purchase_document_tax_company_id_id_uq UNIQUE (company_id, id),
    CONSTRAINT purchase_document_tax_document_rate_uq UNIQUE (document_id, tax_rate_pct),
    CONSTRAINT purchase_document_tax_tenant_company_fk
        FOREIGN KEY (tenant_id, company_id)    REFERENCES company (tenant_id, id),
    CONSTRAINT purchase_document_tax_company_document_fk
        FOREIGN KEY (company_id, document_id)  REFERENCES purchase_document (company_id, id),
    CONSTRAINT purchase_document_tax_tenant_created_by_fk
        FOREIGN KEY (tenant_id, created_by)    REFERENCES app_user (tenant_id, id),
    CONSTRAINT purchase_document_tax_rate_ck   CHECK (tax_rate_pct >= 0 AND tax_rate_pct <= 100),
    CONSTRAINT purchase_document_tax_base_ck   CHECK (base_ht >= 0),
    CONSTRAINT purchase_document_tax_tva_ck    CHECK (tva >= 0)
);
CREATE INDEX purchase_document_tax_tenant_idx ON purchase_document_tax (tenant_id);
COMMENT ON TABLE purchase_document_tax IS
    'TVA breakdown of a validated purchase document, one row per TVA rate (same rules as sales_document_tax). '
    'Σ base_ht = total_ht, Σ tva = total_tva.';

-- ---------- privileges and RLS ----------
-- The default privileges of V10 gave SELECT, INSERT, UPDATE, DELETE: rows are write-once, take UPDATE / DELETE back.
REVOKE UPDATE, DELETE ON sales_document_tax, purchase_document_tax FROM erp_app;

DO $$
DECLARE t TEXT;
BEGIN
    FOREACH t IN ARRAY ARRAY['sales_document_tax', 'purchase_document_tax'] LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY tenant_isolation ON %I
            USING (tenant_id = NULLIF(current_setting(''app.tenant_id'', true), '''')::bigint)
            WITH CHECK (tenant_id = NULLIF(current_setting(''app.tenant_id'', true), '''')::bigint)', t);
    END LOOP;
END $$;

-- ============ BACK-FILL ============
-- Reads documents and lines of ALL tenants and writes the new tables: same solution as V13 / V14 / V17 for a
-- non-superuser owner (FORCE RLS would hide every row without a tenant): NO FORCE for this transaction only, FORCE
-- again below. Flyway runs a PostgreSQL migration in ONE transaction, nobody ever sees the tables without FORCE.
ALTER TABLE sales_document NO FORCE ROW LEVEL SECURITY;
ALTER TABLE sales_document_line NO FORCE ROW LEVEL SECURITY;
ALTER TABLE sales_document_tax NO FORCE ROW LEVEL SECURITY;
ALTER TABLE purchase_document NO FORCE ROW LEVEL SECURITY;
ALTER TABLE purchase_document_line NO FORCE ROW LEVEL SECURITY;
ALTER TABLE purchase_document_tax NO FORCE ROW LEVEL SECURITY;

-- One function for both tables: the documents to fill come from a query text (sales or purchases), the rule is the
-- same. Temporary (pg_temp): it exists only for this migration's session and is dropped at the end.
CREATE FUNCTION pg_temp.v21_backfill(p_docs text, p_lines text, p_target text) RETURNS void
LANGUAGE plpgsql AS $fn$
BEGIN
    EXECUTE format($sql$
        WITH d AS (%1$s),                                        -- id, tenant_id, company_id, discount, no_tva
             r AS (SELECT l.document_id, l.tax_rate_pct::numeric(5,2) AS rate, SUM(l.line_total_ht) AS total
                     FROM (%2$s) l
                     JOIN d ON d.id = l.document_id
                    GROUP BY l.document_id, l.tax_rate_pct::numeric(5,2)),
             s AS (SELECT r.*, SUM(r.total) OVER (PARTITION BY r.document_id) AS subtotal
                     FROM r),
             e AS (SELECT s.*, d.tenant_id, d.company_id, d.discount, d.no_tva,
                          -- exact share with 10 decimals cut down (div = integer division, exact): like
                          -- amount.multiply(weight).divide(total, 10, DOWN) in shared.totals.Allocation
                          CASE WHEN d.discount = 0 OR s.subtotal = 0 THEN 0
                               ELSE div(d.discount * s.total * 10000000000, s.subtotal) / 10000000000 END AS exact
                     FROM s JOIN d ON d.id = s.document_id),
             f AS (SELECT e.*, trunc(e.exact, 2) AS part, e.exact - trunc(e.exact, 2) AS remainder
                     FROM e),
             m AS (SELECT f.*,
                          round((f.discount - SUM(f.part) OVER (PARTITION BY f.document_id)) * 100) AS missing,
                          ROW_NUMBER() OVER (PARTITION BY f.document_id
                                                 ORDER BY f.remainder DESC, f.total DESC, f.rate ASC) AS rank
                     FROM f),
             b AS (SELECT m.*, m.total - (m.part + CASE WHEN m.rank <= m.missing THEN 0.01 ELSE 0 END) AS base
                     FROM m)
        INSERT INTO %3$I (tenant_id, company_id, document_id, tax_rate_pct, base_ht, tva)
        SELECT b.tenant_id, b.company_id, b.document_id, b.rate, b.base,
               CASE WHEN b.no_tva THEN 0 ELSE round(b.base * b.rate / 100, 2) END
          FROM b
         ORDER BY b.document_id, b.rate
    $sql$, p_docs, p_lines, p_target);
END;
$fn$;
-- CLAUDE.md rule for every new function (it is dropped below anyway, in this same transaction)
REVOKE ALL ON FUNCTION pg_temp.v21_backfill(text, text, text) FROM PUBLIC;

SELECT pg_temp.v21_backfill(
    $q$SELECT id, tenant_id, company_id, global_discount_amount AS discount,
              (customer_tva_exempt OR customer_tax_regime = 'IFU' OR company_tax_regime = 'IFU') AS no_tva
         FROM sales_document WHERE status <> 'DRAFT'$q$,
    $q$SELECT document_id, tax_rate_pct, line_total_ht FROM sales_document_line$q$,
    'sales_document_tax');

SELECT pg_temp.v21_backfill(
    $q$SELECT id, tenant_id, company_id, global_discount_amount AS discount, FALSE AS no_tva
         FROM purchase_document WHERE status <> 'DRAFT'$q$,
    $q$SELECT document_id, tax_rate_pct, line_total_ht FROM purchase_document_line$q$,
    'purchase_document_tax');

DROP FUNCTION pg_temp.v21_backfill(text, text, text);

ALTER TABLE sales_document FORCE ROW LEVEL SECURITY;
ALTER TABLE sales_document_line FORCE ROW LEVEL SECURITY;
ALTER TABLE sales_document_tax FORCE ROW LEVEL SECURITY;
ALTER TABLE purchase_document FORCE ROW LEVEL SECURITY;
ALTER TABLE purchase_document_line FORCE ROW LEVEL SECURITY;
ALTER TABLE purchase_document_tax FORCE ROW LEVEL SECURITY;

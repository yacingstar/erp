-- ============ GROUP 4: PURCHASES ============
-- Mirrors the sales schema (V4 + V5). One document table (purchase_document) holds purchase order,
-- goods receipt (BR), supplier invoice and supplier credit note, told apart by doc_type.
-- Same conventions as V2/V3/V4:
--   * every table belongs to ONE company, UNIQUE (company_id, id) is the target of composite FKs;
--   * (tenant_id, company_id) -> company and (tenant_id, user) -> app_user block cross-tenant links;
--   * (company_id, x_id) -> x (company_id, id) blocks cross-company links.

-- ---------- purchase_document ----------
CREATE TABLE purchase_document (
    id                       BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id                BIGINT  NOT NULL REFERENCES tenant(id),
    company_id               BIGINT  NOT NULL REFERENCES company(id),
    doc_type                 TEXT    NOT NULL,                      -- ORDER / RECEIPT (BR) / INVOICE / CREDIT_NOTE
    status                   TEXT    NOT NULL DEFAULT 'DRAFT',
    number                   TEXT,                                  -- our internal number, assigned at validation (gapless)
    doc_date                 DATE    NOT NULL DEFAULT CURRENT_DATE,
    due_date                 DATE,
    currency                 CHAR(3) NOT NULL DEFAULT 'DZD',
    depot_id                 BIGINT  NOT NULL,
    supplier_id              BIGINT  NOT NULL,
    -- supplier snapshot (copied at validation)
    supplier_name            TEXT    NOT NULL,
    supplier_address         TEXT,
    supplier_wilaya          TEXT,
    supplier_rc              TEXT,
    supplier_nif             TEXT,
    supplier_nis             TEXT,
    supplier_ai              TEXT,
    -- our own tax regime, snapshot at validation
    company_tax_regime       TEXT    NOT NULL,
    -- the supplier's own invoice reference
    supplier_invoice_number  TEXT,
    supplier_invoice_date    DATE,
    -- behaviour flags
    moves_stock              BOOLEAN NOT NULL DEFAULT FALSE,
    payment_method           TEXT,
    -- totals
    global_discount_pct      NUMERIC(5,2)  NOT NULL DEFAULT 0,
    subtotal_ht              NUMERIC(18,2) NOT NULL DEFAULT 0,
    global_discount_amount   NUMERIC(18,2) NOT NULL DEFAULT 0,
    total_ht                 NUMERIC(18,2) NOT NULL DEFAULT 0,
    total_tva                NUMERIC(18,2) NOT NULL DEFAULT 0,
    stamp_duty               NUMERIC(18,2) NOT NULL DEFAULT 0,
    landed_cost_total        NUMERIC(18,2) NOT NULL DEFAULT 0,
    total_ttc                NUMERIC(18,2) NOT NULL DEFAULT 0,
    -- links and life cycle
    source_document_id       BIGINT,                                -- credit note -> invoice, receipt -> order, invoice -> order...
    validated_at             TIMESTAMPTZ,
    validated_by             BIGINT,
    cancelled_at             TIMESTAMPTZ,
    cancelled_by             BIGINT,
    cancel_reason            TEXT,
    notes                    TEXT,
    created_at               TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by               BIGINT,
    updated_at               TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by               BIGINT,
    CONSTRAINT purchase_document_company_id_id_uq UNIQUE (company_id, id),
    -- foreign keys
    CONSTRAINT purchase_document_tenant_company_fk
        FOREIGN KEY (tenant_id, company_id)           REFERENCES company (tenant_id, id),
    CONSTRAINT purchase_document_company_depot_fk
        FOREIGN KEY (company_id, depot_id)            REFERENCES depot (company_id, id),
    CONSTRAINT purchase_document_company_supplier_fk
        FOREIGN KEY (company_id, supplier_id)         REFERENCES supplier (company_id, id),
    CONSTRAINT purchase_document_company_source_fk
        FOREIGN KEY (company_id, source_document_id)  REFERENCES purchase_document (company_id, id),
    CONSTRAINT purchase_document_tenant_validated_by_fk
        FOREIGN KEY (tenant_id, validated_by)         REFERENCES app_user (tenant_id, id),
    CONSTRAINT purchase_document_tenant_cancelled_by_fk
        FOREIGN KEY (tenant_id, cancelled_by)         REFERENCES app_user (tenant_id, id),
    -- value checks
    CONSTRAINT purchase_document_doc_type_ck
        CHECK (doc_type IN ('ORDER', 'RECEIPT', 'INVOICE', 'CREDIT_NOTE')),
    CONSTRAINT purchase_document_status_ck
        CHECK (status IN ('DRAFT', 'VALIDATED', 'CANCELLED')),
    CONSTRAINT purchase_document_currency_ck
        CHECK (currency ~ '^[A-Z]{3}$'),
    CONSTRAINT purchase_document_company_tax_regime_ck
        CHECK (company_tax_regime IN ('NORMAL', 'IFU')),
    CONSTRAINT purchase_document_payment_method_ck
        CHECK (payment_method IS NULL OR payment_method IN ('CASH', 'CHEQUE', 'TRANSFER', 'CARD', 'TERM')),
    CONSTRAINT purchase_document_global_discount_pct_ck
        CHECK (global_discount_pct >= 0 AND global_discount_pct <= 100),
    CONSTRAINT purchase_document_subtotal_ht_ck            CHECK (subtotal_ht >= 0),
    CONSTRAINT purchase_document_global_discount_amount_ck CHECK (global_discount_amount >= 0),
    CONSTRAINT purchase_document_total_ht_ck               CHECK (total_ht >= 0),
    CONSTRAINT purchase_document_total_tva_ck              CHECK (total_tva >= 0),
    CONSTRAINT purchase_document_stamp_duty_ck             CHECK (stamp_duty >= 0),
    CONSTRAINT purchase_document_landed_cost_total_ck      CHECK (landed_cost_total >= 0),
    CONSTRAINT purchase_document_total_ttc_ck              CHECK (total_ttc >= 0),
    -- business rules
    CONSTRAINT purchase_document_source_not_self_ck
        CHECK (source_document_id IS NULL OR source_document_id <> id),
    CONSTRAINT purchase_document_number_required_ck
        CHECK (status = 'DRAFT' OR number IS NOT NULL),
    CONSTRAINT purchase_document_validated_at_required_ck
        CHECK (status <> 'VALIDATED' OR validated_at IS NOT NULL),
    CONSTRAINT purchase_document_cancel_only_order_receipt_ck
        CHECK (status <> 'CANCELLED' OR doc_type IN ('ORDER', 'RECEIPT')),
    CONSTRAINT purchase_document_cancel_info_required_ck
        CHECK (status <> 'CANCELLED' OR (cancelled_at IS NOT NULL AND cancel_reason IS NOT NULL)),
    CONSTRAINT purchase_document_order_no_stock_ck
        CHECK (doc_type <> 'ORDER' OR NOT moves_stock),
    CONSTRAINT purchase_document_credit_note_source_ck
        CHECK (doc_type <> 'CREDIT_NOTE' OR source_document_id IS NOT NULL),
    CONSTRAINT purchase_document_supplier_invoice_number_required_ck
        CHECK (status <> 'VALIDATED' OR doc_type NOT IN ('INVOICE', 'CREDIT_NOTE')
               OR supplier_invoice_number IS NOT NULL)
);
CREATE INDEX purchase_document_tenant_idx ON purchase_document (tenant_id);
CREATE UNIQUE INDEX purchase_document_company_type_number_uq ON purchase_document (company_id, doc_type, number)
    WHERE number IS NOT NULL;                    -- our number unique per company + document type
CREATE UNIQUE INDEX purchase_document_supplier_invoice_uq
    ON purchase_document (company_id, supplier_id, doc_type, supplier_invoice_number)
    WHERE supplier_invoice_number IS NOT NULL;   -- the same supplier bill can't be entered twice
CREATE INDEX purchase_document_company_type_status_idx ON purchase_document (company_id, doc_type, status);
CREATE INDEX purchase_document_company_supplier_date_idx ON purchase_document (company_id, supplier_id, doc_date);
CREATE INDEX purchase_document_company_date_idx ON purchase_document (company_id, doc_date);
COMMENT ON TABLE purchase_document IS
    'Purchase order, goods receipt (BR), supplier invoice and supplier credit note in one table, told apart by doc_type.';
COMMENT ON COLUMN purchase_document.supplier_name IS
    'The supplier_* columns are a snapshot copied at validation.';
COMMENT ON COLUMN purchase_document.company_tax_regime IS
    'Tax regime of our company, copied at validation. It decides whether purchase TVA is part of the cost '
    '(IFU: yes, TVA is not recoverable) or not (NORMAL: TVA is recoverable).';
COMMENT ON COLUMN purchase_document.supplier_invoice_number IS
    'Number printed on the supplier''s own invoice (or credit note). Required once an INVOICE or CREDIT_NOTE '
    'is validated and unique per supplier.';
COMMENT ON COLUMN purchase_document.stamp_duty IS
    'Stamp duty is copied from the supplier''s invoice, not computed by the application.';
COMMENT ON COLUMN purchase_document.landed_cost_total IS
    'Sum of the purchase_landed_cost rows of the document (transport, unloading, customs...), computed by the application.';
COMMENT ON COLUMN purchase_document.subtotal_ht IS
    'Totals are computed by the application following the rules in BLUEPRINT.md.';

-- ---------- purchase_document_line ----------
CREATE TABLE purchase_document_line (
    id                  BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id           BIGINT  NOT NULL REFERENCES tenant(id),
    company_id          BIGINT  NOT NULL REFERENCES company(id),
    document_id         BIGINT  NOT NULL,
    line_no             INT     NOT NULL,
    product_id          BIGINT  NOT NULL,
    packaging_id        BIGINT,                                     -- NULL = base unit
    description         TEXT    NOT NULL,
    quantity            NUMERIC(18,3) NOT NULL,
    qty_base            NUMERIC(18,3) NOT NULL,
    unit_price_ht       NUMERIC(18,4) NOT NULL,
    discount_pct        NUMERIC(5,2)  NOT NULL DEFAULT 0,
    tax_rate_id         BIGINT  NOT NULL,
    tax_rate_pct        NUMERIC(5,2)  NOT NULL,
    line_total_ht       NUMERIC(18,2) NOT NULL,
    landed_cost_amount  NUMERIC(18,2) NOT NULL DEFAULT 0,
    unit_cost           NUMERIC(18,4),
    source_line_id      BIGINT,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by          BIGINT,
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by          BIGINT,
    CONSTRAINT purchase_document_line_company_id_id_uq UNIQUE (company_id, id),
    CONSTRAINT purchase_document_line_document_line_no_uq UNIQUE (document_id, line_no),
    -- foreign keys
    CONSTRAINT purchase_document_line_tenant_company_fk
        FOREIGN KEY (tenant_id, company_id)          REFERENCES company (tenant_id, id),
    CONSTRAINT purchase_document_line_company_document_fk
        FOREIGN KEY (company_id, document_id)        REFERENCES purchase_document (company_id, id),
    CONSTRAINT purchase_document_line_company_product_fk
        FOREIGN KEY (company_id, product_id)         REFERENCES product (company_id, id),
    CONSTRAINT purchase_document_line_company_packaging_fk
        FOREIGN KEY (company_id, packaging_id)       REFERENCES product_packaging (company_id, id),
    CONSTRAINT purchase_document_line_product_packaging_fk
        FOREIGN KEY (product_id, packaging_id)       REFERENCES product_packaging (product_id, id),
    CONSTRAINT purchase_document_line_company_tax_rate_fk
        FOREIGN KEY (company_id, tax_rate_id)        REFERENCES tax_rate (company_id, id),
    CONSTRAINT purchase_document_line_company_source_line_fk
        FOREIGN KEY (company_id, source_line_id)     REFERENCES purchase_document_line (company_id, id),
    -- value checks
    CONSTRAINT purchase_document_line_line_no_ck             CHECK (line_no > 0),
    CONSTRAINT purchase_document_line_quantity_ck            CHECK (quantity > 0),
    CONSTRAINT purchase_document_line_qty_base_ck            CHECK (qty_base > 0),
    CONSTRAINT purchase_document_line_unit_price_ht_ck       CHECK (unit_price_ht >= 0),
    CONSTRAINT purchase_document_line_discount_pct_ck        CHECK (discount_pct >= 0 AND discount_pct <= 100),
    CONSTRAINT purchase_document_line_tax_rate_pct_ck        CHECK (tax_rate_pct >= 0 AND tax_rate_pct <= 100),
    CONSTRAINT purchase_document_line_line_total_ht_ck       CHECK (line_total_ht >= 0),
    CONSTRAINT purchase_document_line_landed_cost_amount_ck  CHECK (landed_cost_amount >= 0),
    CONSTRAINT purchase_document_line_unit_cost_ck           CHECK (unit_cost IS NULL OR unit_cost >= 0),
    -- business rules
    CONSTRAINT purchase_document_line_source_not_self_ck
        CHECK (source_line_id IS NULL OR source_line_id <> id)
);
CREATE INDEX purchase_document_line_tenant_idx ON purchase_document_line (tenant_id);
CREATE INDEX purchase_document_line_company_product_idx ON purchase_document_line (company_id, product_id);
COMMENT ON COLUMN purchase_document_line.quantity IS
    'Quantity in the chosen packaging (or in the base unit when packaging_id is NULL).';
COMMENT ON COLUMN purchase_document_line.qty_base IS
    'quantity x qty_per_package, in the product base unit. This is the value the stock module uses.';
COMMENT ON COLUMN purchase_document_line.description IS
    'description, unit_price_ht and tax_rate_pct are snapshots: later changes to the product do not alter the document.';
COMMENT ON COLUMN purchase_document_line.source_line_id IS
    'A reception line points to its order line. The quantity remaining to receive is computed '
    '(ordered qty - sum of received qty), never stored.';
COMMENT ON COLUMN purchase_document_line.landed_cost_amount IS
    'Share of the document landed costs (purchase_landed_cost) allocated to this line by the application.';
COMMENT ON COLUMN purchase_document_line.unit_cost IS
    'Real cost per base unit, computed by the application. '
    'NORMAL regime: (line_total_ht + landed_cost_amount) / qty_base. '
    'IFU regime: (line_total_ht + line TVA + landed_cost_amount) / qty_base.';

-- ---------- purchase_invoice_receipt ----------
CREATE TABLE purchase_invoice_receipt (
    id           BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id    BIGINT  NOT NULL REFERENCES tenant(id),
    company_id   BIGINT  NOT NULL REFERENCES company(id),
    invoice_id   BIGINT  NOT NULL,
    receipt_id   BIGINT  NOT NULL,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by   BIGINT,
    updated_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by   BIGINT,
    CONSTRAINT purchase_invoice_receipt_company_id_id_uq UNIQUE (company_id, id),
    CONSTRAINT purchase_invoice_receipt_receipt_uq UNIQUE (receipt_id),          -- a receipt can be invoiced only once
    CONSTRAINT purchase_invoice_receipt_invoice_receipt_uq UNIQUE (invoice_id, receipt_id),
    CONSTRAINT purchase_invoice_receipt_tenant_company_fk
        FOREIGN KEY (tenant_id, company_id)      REFERENCES company (tenant_id, id),
    CONSTRAINT purchase_invoice_receipt_company_invoice_fk
        FOREIGN KEY (company_id, invoice_id)     REFERENCES purchase_document (company_id, id),
    CONSTRAINT purchase_invoice_receipt_company_receipt_fk
        FOREIGN KEY (company_id, receipt_id)     REFERENCES purchase_document (company_id, id),
    CONSTRAINT purchase_invoice_receipt_not_same_ck CHECK (invoice_id <> receipt_id)
);
CREATE INDEX purchase_invoice_receipt_tenant_idx ON purchase_invoice_receipt (tenant_id);
COMMENT ON TABLE purchase_invoice_receipt IS
    'Links a supplier invoice to the goods receipts (BR) it bills. An invoice created from receipts has '
    'moves_stock = false (stock already entered with the receipts). The application checks the document types '
    'and that both documents have the same supplier.';

-- ---------- purchase_landed_cost ----------
CREATE TABLE purchase_landed_cost (
    id                 BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id          BIGINT  NOT NULL REFERENCES tenant(id),
    company_id         BIGINT  NOT NULL REFERENCES company(id),
    document_id        BIGINT  NOT NULL,
    description        TEXT    NOT NULL,
    amount_ht          NUMERIC(18,2) NOT NULL,
    supplier_id        BIGINT,                                      -- the transporter, if known
    allocation_method  TEXT    NOT NULL DEFAULT 'VALUE',
    created_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by         BIGINT,
    updated_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by         BIGINT,
    CONSTRAINT purchase_landed_cost_company_id_id_uq UNIQUE (company_id, id),
    CONSTRAINT purchase_landed_cost_tenant_company_fk
        FOREIGN KEY (tenant_id, company_id)      REFERENCES company (tenant_id, id),
    CONSTRAINT purchase_landed_cost_company_document_fk
        FOREIGN KEY (company_id, document_id)    REFERENCES purchase_document (company_id, id),
    CONSTRAINT purchase_landed_cost_company_supplier_fk
        FOREIGN KEY (company_id, supplier_id)    REFERENCES supplier (company_id, id),
    CONSTRAINT purchase_landed_cost_amount_ht_ck CHECK (amount_ht > 0),
    CONSTRAINT purchase_landed_cost_allocation_method_ck
        CHECK (allocation_method IN ('VALUE', 'QUANTITY'))
);
CREATE INDEX purchase_landed_cost_tenant_idx ON purchase_landed_cost (tenant_id);
CREATE INDEX purchase_landed_cost_company_document_idx ON purchase_landed_cost (company_id, document_id);
COMMENT ON TABLE purchase_landed_cost IS
    'Extra costs (transport, unloading, customs...) spread over the document lines by the application, '
    'by value or by quantity. Only allowed on documents that move stock (application rule).';

-- ============ ROW-LEVEL SECURITY ============
-- Same policy as V1/V2/V4: no tenant set → no rows visible
DO $$
DECLARE t TEXT;
BEGIN
    FOREACH t IN ARRAY ARRAY['purchase_document', 'purchase_document_line',
                             'purchase_invoice_receipt', 'purchase_landed_cost'] LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY tenant_isolation ON %I
            USING (tenant_id = current_setting(''app.tenant_id'', true)::bigint)
            WITH CHECK (tenant_id = current_setting(''app.tenant_id'', true)::bigint)', t);
    END LOOP;
END $$;

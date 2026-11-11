-- ============ GROUP 3: SALES ============
-- One document table (sales_document) holds proforma, delivery note (BL), invoice and credit note (avoir),
-- told apart by doc_type. Same conventions as V2/V3:
--   * every table belongs to ONE company, UNIQUE (company_id, id) is the target of composite FKs;
--   * (tenant_id, company_id) -> company and (tenant_id, user) -> app_user block cross-tenant links;
--   * (company_id, x_id) -> x (company_id, id) blocks cross-company links.

-- ---------- stamp_duty_bracket ----------
CREATE TABLE stamp_duty_bracket (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id   BIGINT  NOT NULL REFERENCES tenant(id),
    company_id  BIGINT  NOT NULL REFERENCES company(id),
    valid_from  DATE    NOT NULL,                                   -- date this bracket starts to apply
    amount_from NUMERIC(18,2) NOT NULL DEFAULT 0,                   -- bracket lower limit
    amount_to   NUMERIC(18,2),                                      -- NULL = no upper limit
    rate_pct    NUMERIC(5,2)  NOT NULL,                             -- 1.00 = 1 %
    min_amount  NUMERIC(18,2) NOT NULL DEFAULT 0,                   -- minimum duty for this bracket
    active      BOOLEAN NOT NULL DEFAULT TRUE,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by  BIGINT,
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by  BIGINT,
    CONSTRAINT stamp_duty_bracket_company_id_id_uq UNIQUE (company_id, id),
    CONSTRAINT stamp_duty_bracket_tenant_company_fk
        FOREIGN KEY (tenant_id, company_id) REFERENCES company (tenant_id, id),
    CONSTRAINT stamp_duty_bracket_rate_pct_ck  CHECK (rate_pct >= 0 AND rate_pct <= 100),
    CONSTRAINT stamp_duty_bracket_range_ck     CHECK (amount_to IS NULL OR amount_to > amount_from)
);
CREATE INDEX stamp_duty_bracket_tenant_idx ON stamp_duty_bracket (tenant_id);
COMMENT ON TABLE stamp_duty_bracket IS
    'Stamp duty (droit de timbre) brackets for invoices paid in cash. Values come from the current '
    'Loi de Finances and are entered by the company, never hard-coded.';

-- ---------- sales_document ----------
CREATE TABLE sales_document (
    id                     BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id              BIGINT  NOT NULL REFERENCES tenant(id),
    company_id             BIGINT  NOT NULL REFERENCES company(id),
    doc_type               TEXT    NOT NULL,                        -- PROFORMA / DELIVERY (BL) / INVOICE / CREDIT_NOTE
    status                 TEXT    NOT NULL DEFAULT 'DRAFT',
    number                 TEXT,                                    -- assigned at validation (gapless)
    doc_date               DATE    NOT NULL DEFAULT CURRENT_DATE,
    due_date               DATE,
    depot_id               BIGINT  NOT NULL,
    customer_id            BIGINT  NOT NULL,
    price_level_id         BIGINT  NOT NULL,
    -- customer snapshot (copied at validation)
    customer_name          TEXT    NOT NULL,
    customer_address       TEXT,
    customer_wilaya        TEXT,
    customer_rc            TEXT,
    customer_nif           TEXT,
    customer_nis           TEXT,
    customer_ai            TEXT,
    customer_tax_regime    TEXT    NOT NULL,
    customer_tva_exempt    BOOLEAN NOT NULL,
    -- behaviour flags
    moves_stock            BOOLEAN NOT NULL DEFAULT FALSE,
    is_counter_sale        BOOLEAN NOT NULL DEFAULT FALSE,
    payment_method         TEXT,
    -- totals
    global_discount_pct    NUMERIC(5,2)  NOT NULL DEFAULT 0,
    subtotal_ht            NUMERIC(18,2) NOT NULL DEFAULT 0,
    global_discount_amount NUMERIC(18,2) NOT NULL DEFAULT 0,
    total_ht               NUMERIC(18,2) NOT NULL DEFAULT 0,
    total_tva              NUMERIC(18,2) NOT NULL DEFAULT 0,
    stamp_duty             NUMERIC(18,2) NOT NULL DEFAULT 0,
    total_ttc              NUMERIC(18,2) NOT NULL DEFAULT 0,
    -- links and life cycle
    source_document_id     BIGINT,                                  -- credit note -> invoice, invoice -> proforma...
    validated_at           TIMESTAMPTZ,
    validated_by           BIGINT,
    cancelled_at           TIMESTAMPTZ,
    cancelled_by           BIGINT,
    cancel_reason          TEXT,
    notes                  TEXT,
    created_at             TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by             BIGINT,
    updated_at             TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by             BIGINT,
    CONSTRAINT sales_document_company_id_id_uq UNIQUE (company_id, id),
    -- foreign keys
    CONSTRAINT sales_document_tenant_company_fk
        FOREIGN KEY (tenant_id, company_id)         REFERENCES company (tenant_id, id),
    CONSTRAINT sales_document_company_depot_fk
        FOREIGN KEY (company_id, depot_id)          REFERENCES depot (company_id, id),
    CONSTRAINT sales_document_company_customer_fk
        FOREIGN KEY (company_id, customer_id)       REFERENCES customer (company_id, id),
    CONSTRAINT sales_document_company_price_level_fk
        FOREIGN KEY (company_id, price_level_id)    REFERENCES price_level (company_id, id),
    CONSTRAINT sales_document_company_source_fk
        FOREIGN KEY (company_id, source_document_id) REFERENCES sales_document (company_id, id),
    CONSTRAINT sales_document_tenant_validated_by_fk
        FOREIGN KEY (tenant_id, validated_by)       REFERENCES app_user (tenant_id, id),
    CONSTRAINT sales_document_tenant_cancelled_by_fk
        FOREIGN KEY (tenant_id, cancelled_by)       REFERENCES app_user (tenant_id, id),
    -- value checks
    CONSTRAINT sales_document_doc_type_ck
        CHECK (doc_type IN ('PROFORMA', 'DELIVERY', 'INVOICE', 'CREDIT_NOTE')),
    CONSTRAINT sales_document_status_ck
        CHECK (status IN ('DRAFT', 'VALIDATED', 'CANCELLED')),
    CONSTRAINT sales_document_customer_tax_regime_ck
        CHECK (customer_tax_regime IN ('NORMAL', 'IFU')),
    CONSTRAINT sales_document_payment_method_ck
        CHECK (payment_method IS NULL OR payment_method IN ('CASH', 'CHEQUE', 'TRANSFER', 'CARD', 'TERM')),
    CONSTRAINT sales_document_global_discount_pct_ck
        CHECK (global_discount_pct >= 0 AND global_discount_pct <= 100),
    CONSTRAINT sales_document_subtotal_ht_ck            CHECK (subtotal_ht >= 0),
    CONSTRAINT sales_document_global_discount_amount_ck CHECK (global_discount_amount >= 0),
    CONSTRAINT sales_document_total_ht_ck               CHECK (total_ht >= 0),
    CONSTRAINT sales_document_total_tva_ck              CHECK (total_tva >= 0),
    CONSTRAINT sales_document_stamp_duty_ck             CHECK (stamp_duty >= 0),
    CONSTRAINT sales_document_total_ttc_ck              CHECK (total_ttc >= 0),
    -- business rules
    CONSTRAINT sales_document_number_required_ck
        CHECK (status = 'DRAFT' OR number IS NOT NULL),
    CONSTRAINT sales_document_validated_at_required_ck
        CHECK (status <> 'VALIDATED' OR validated_at IS NOT NULL),
    CONSTRAINT sales_document_cancel_only_proforma_delivery_ck
        CHECK (status <> 'CANCELLED' OR doc_type IN ('PROFORMA', 'DELIVERY')),
    CONSTRAINT sales_document_cancel_info_required_ck
        CHECK (status <> 'CANCELLED' OR (cancelled_at IS NOT NULL AND cancel_reason IS NOT NULL)),
    CONSTRAINT sales_document_proforma_no_stock_ck
        CHECK (doc_type <> 'PROFORMA' OR NOT moves_stock),
    CONSTRAINT sales_document_credit_note_source_ck
        CHECK (doc_type <> 'CREDIT_NOTE' OR source_document_id IS NOT NULL),
    CONSTRAINT sales_document_counter_sale_invoice_only_ck
        CHECK (NOT is_counter_sale OR doc_type = 'INVOICE')
);
CREATE INDEX sales_document_tenant_idx ON sales_document (tenant_id);
CREATE UNIQUE INDEX sales_document_company_type_number_uq ON sales_document (company_id, doc_type, number)
    WHERE number IS NOT NULL;                    -- legal number unique per company + document type
CREATE INDEX sales_document_company_type_status_idx ON sales_document (company_id, doc_type, status);
CREATE INDEX sales_document_company_customer_date_idx ON sales_document (company_id, customer_id, doc_date);
CREATE INDEX sales_document_company_date_idx ON sales_document (company_id, doc_date);
COMMENT ON TABLE sales_document IS
    'Proforma, delivery note (BL), invoice and credit note in one table, told apart by doc_type.';
COMMENT ON COLUMN sales_document.customer_name IS
    'The customer_* columns are a snapshot copied at validation and printed on the document.';
COMMENT ON COLUMN sales_document.subtotal_ht IS
    'Totals are computed by the application following the rules in BLUEPRINT.md.';

-- ---------- sales_document_line ----------
CREATE TABLE sales_document_line (
    id               BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id        BIGINT  NOT NULL REFERENCES tenant(id),
    company_id       BIGINT  NOT NULL REFERENCES company(id),
    document_id      BIGINT  NOT NULL,
    line_no          INT     NOT NULL,
    product_id       BIGINT  NOT NULL,
    packaging_id     BIGINT,                                       -- NULL = base unit
    description      TEXT    NOT NULL,
    quantity         NUMERIC(18,3) NOT NULL,
    qty_base         NUMERIC(18,3) NOT NULL,
    unit_price_ht    NUMERIC(18,4) NOT NULL,
    discount_pct     NUMERIC(5,2)  NOT NULL DEFAULT 0,
    tax_rate_id      BIGINT  NOT NULL,
    tax_rate_pct     NUMERIC(5,2)  NOT NULL,
    line_total_ht    NUMERIC(18,2) NOT NULL,
    unit_cost        NUMERIC(18,4),
    source_line_id   BIGINT,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by       BIGINT,
    updated_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by       BIGINT,
    CONSTRAINT sales_document_line_company_id_id_uq UNIQUE (company_id, id),
    CONSTRAINT sales_document_line_document_line_no_uq UNIQUE (document_id, line_no),
    -- foreign keys
    CONSTRAINT sales_document_line_tenant_company_fk
        FOREIGN KEY (tenant_id, company_id)          REFERENCES company (tenant_id, id),
    CONSTRAINT sales_document_line_company_document_fk
        FOREIGN KEY (company_id, document_id)        REFERENCES sales_document (company_id, id),
    CONSTRAINT sales_document_line_company_product_fk
        FOREIGN KEY (company_id, product_id)         REFERENCES product (company_id, id),
    CONSTRAINT sales_document_line_company_packaging_fk
        FOREIGN KEY (company_id, packaging_id)       REFERENCES product_packaging (company_id, id),
    CONSTRAINT sales_document_line_product_packaging_fk
        FOREIGN KEY (product_id, packaging_id)       REFERENCES product_packaging (product_id, id),
    CONSTRAINT sales_document_line_company_tax_rate_fk
        FOREIGN KEY (company_id, tax_rate_id)        REFERENCES tax_rate (company_id, id),
    CONSTRAINT sales_document_line_company_source_line_fk
        FOREIGN KEY (company_id, source_line_id)     REFERENCES sales_document_line (company_id, id),
    -- value checks
    CONSTRAINT sales_document_line_line_no_ck        CHECK (line_no > 0),
    CONSTRAINT sales_document_line_quantity_ck       CHECK (quantity > 0),
    CONSTRAINT sales_document_line_qty_base_ck       CHECK (qty_base > 0),
    CONSTRAINT sales_document_line_unit_price_ht_ck  CHECK (unit_price_ht >= 0),
    CONSTRAINT sales_document_line_discount_pct_ck   CHECK (discount_pct >= 0 AND discount_pct <= 100),
    CONSTRAINT sales_document_line_tax_rate_pct_ck   CHECK (tax_rate_pct >= 0 AND tax_rate_pct <= 100),
    CONSTRAINT sales_document_line_line_total_ht_ck  CHECK (line_total_ht >= 0),
    CONSTRAINT sales_document_line_unit_cost_ck      CHECK (unit_cost IS NULL OR unit_cost >= 0)
);
CREATE INDEX sales_document_line_tenant_idx ON sales_document_line (tenant_id);
CREATE INDEX sales_document_line_company_product_idx ON sales_document_line (company_id, product_id);
COMMENT ON COLUMN sales_document_line.quantity IS
    'Quantity in the chosen packaging (or in the base unit when packaging_id is NULL).';
COMMENT ON COLUMN sales_document_line.qty_base IS
    'quantity x qty_per_package, in the product base unit. This is the value the stock module uses.';
COMMENT ON COLUMN sales_document_line.description IS
    'description, unit_price_ht and tax_rate_pct are snapshots: later changes to the product do not alter the document.';

-- ---------- sales_invoice_delivery ----------
CREATE TABLE sales_invoice_delivery (
    id           BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id    BIGINT  NOT NULL REFERENCES tenant(id),
    company_id   BIGINT  NOT NULL REFERENCES company(id),
    invoice_id   BIGINT  NOT NULL,
    delivery_id  BIGINT  NOT NULL,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by   BIGINT,
    updated_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by   BIGINT,
    CONSTRAINT sales_invoice_delivery_company_id_id_uq UNIQUE (company_id, id),
    CONSTRAINT sales_invoice_delivery_delivery_uq UNIQUE (delivery_id),          -- a BL can be invoiced only once
    CONSTRAINT sales_invoice_delivery_invoice_delivery_uq UNIQUE (invoice_id, delivery_id),
    CONSTRAINT sales_invoice_delivery_tenant_company_fk
        FOREIGN KEY (tenant_id, company_id)      REFERENCES company (tenant_id, id),
    CONSTRAINT sales_invoice_delivery_company_invoice_fk
        FOREIGN KEY (company_id, invoice_id)     REFERENCES sales_document (company_id, id),
    CONSTRAINT sales_invoice_delivery_company_delivery_fk
        FOREIGN KEY (company_id, delivery_id)    REFERENCES sales_document (company_id, id),
    CONSTRAINT sales_invoice_delivery_not_same_ck CHECK (invoice_id <> delivery_id)
);
CREATE INDEX sales_invoice_delivery_tenant_idx ON sales_invoice_delivery (tenant_id);
COMMENT ON TABLE sales_invoice_delivery IS
    'Links an invoice to the delivery notes (BL) it bills. An invoice created from BLs has moves_stock = false '
    '(stock already left with the BLs). The application checks the document types and that both documents '
    'have the same customer.';

-- ============ ROW-LEVEL SECURITY ============
-- Same policy as V1/V2: no tenant set → no rows visible
DO $$
DECLARE t TEXT;
BEGIN
    FOREACH t IN ARRAY ARRAY['stamp_duty_bracket', 'sales_document', 'sales_document_line',
                             'sales_invoice_delivery'] LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY tenant_isolation ON %I
            USING (tenant_id = current_setting(''app.tenant_id'', true)::bigint)
            WITH CHECK (tenant_id = current_setting(''app.tenant_id'', true)::bigint)', t);
    END LOOP;
END $$;

-- ============ GROUP 5: STOCK ============
-- Stock is a ledger (stock_move, insert-only) plus a balance cache (stock_level) kept in sync by a trigger.
-- Same conventions as V2/V3/V4/V6:
--   * every table belongs to ONE company, UNIQUE (company_id, id) is the target of composite FKs;
--   * (tenant_id, company_id) -> company and (tenant_id, user) -> app_user block cross-tenant links;
--   * (company_id, x_id) -> x (company_id, id) blocks cross-company links;
--   * (product_id, lot_id) -> stock_lot (product_id, id) makes sure a lot belongs to the row's product.
-- Quantities in this file are always in the product base unit (except *_line.quantity, in the packaging).

-- ---------- company setting ----------
ALTER TABLE company
    ADD COLUMN allow_negative_stock BOOLEAN NOT NULL DEFAULT FALSE;
COMMENT ON COLUMN company.allow_negative_stock IS
    'Company setting. FALSE (default): a stock move that would make a stock level negative is refused '
    'by the stock_move trigger. TRUE: negative stock is allowed.';

-- ---------- stock_lot ----------
CREATE TABLE stock_lot (
    id           BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id    BIGINT  NOT NULL REFERENCES tenant(id),
    company_id   BIGINT  NOT NULL REFERENCES company(id),
    product_id   BIGINT  NOT NULL,
    lot_number   TEXT    NOT NULL,                                  -- printed on the packaging by the maker
    expiry_date  DATE,                                              -- NULL = no expiry
    active       BOOLEAN NOT NULL DEFAULT TRUE,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by   BIGINT,
    updated_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by   BIGINT,
    CONSTRAINT stock_lot_company_id_id_uq UNIQUE (company_id, id),
    CONSTRAINT stock_lot_product_id_id_uq UNIQUE (product_id, id),  -- target of the "lot belongs to product" FKs
    CONSTRAINT stock_lot_company_product_lot_number_uq UNIQUE (company_id, product_id, lot_number),
    CONSTRAINT stock_lot_tenant_company_fk
        FOREIGN KEY (tenant_id, company_id)      REFERENCES company (tenant_id, id),
    CONSTRAINT stock_lot_company_product_fk
        FOREIGN KEY (company_id, product_id)     REFERENCES product (company_id, id)
);
CREATE INDEX stock_lot_tenant_idx ON stock_lot (tenant_id);
CREATE INDEX stock_lot_company_product_expiry_idx ON stock_lot (company_id, product_id, expiry_date);
COMMENT ON TABLE stock_lot IS
    'Lot (batch) of a product, with its expiry date. Used when product.track_lots is TRUE. '
    'The application suggests lots by FEFO (first expired, first out).';

-- ---------- lot on sales and purchase lines ----------
ALTER TABLE sales_document_line
    ADD COLUMN lot_id BIGINT;
ALTER TABLE sales_document_line
    ADD CONSTRAINT sales_document_line_product_lot_fk
    FOREIGN KEY (product_id, lot_id) REFERENCES stock_lot (product_id, id);
ALTER TABLE sales_document_line
    ADD CONSTRAINT sales_document_line_company_lot_fk
    FOREIGN KEY (company_id, lot_id) REFERENCES stock_lot (company_id, id);
COMMENT ON COLUMN sales_document_line.lot_id IS
    'Lot sold, for products tracked by lot (NULL otherwise). Must belong to the line''s product.';

ALTER TABLE purchase_document_line
    ADD COLUMN lot_id BIGINT;
ALTER TABLE purchase_document_line
    ADD CONSTRAINT purchase_document_line_product_lot_fk
    FOREIGN KEY (product_id, lot_id) REFERENCES stock_lot (product_id, id);
ALTER TABLE purchase_document_line
    ADD CONSTRAINT purchase_document_line_company_lot_fk
    FOREIGN KEY (company_id, lot_id) REFERENCES stock_lot (company_id, id);
COMMENT ON COLUMN purchase_document_line.lot_id IS
    'Lot received, for products tracked by lot (NULL otherwise). Must belong to the line''s product.';

-- ---------- stock_transfer ----------
CREATE TABLE stock_transfer (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id       BIGINT  NOT NULL REFERENCES tenant(id),
    company_id      BIGINT  NOT NULL REFERENCES company(id),
    status          TEXT    NOT NULL DEFAULT 'DRAFT',
    number          TEXT,                                           -- assigned at validation (gapless)
    doc_date        DATE    NOT NULL DEFAULT CURRENT_DATE,
    from_depot_id   BIGINT  NOT NULL,
    to_depot_id     BIGINT  NOT NULL,
    notes           TEXT,
    validated_at    TIMESTAMPTZ,
    validated_by    BIGINT,
    cancelled_at    TIMESTAMPTZ,
    cancelled_by    BIGINT,
    cancel_reason   TEXT,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by      BIGINT,
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by      BIGINT,
    CONSTRAINT stock_transfer_company_id_id_uq UNIQUE (company_id, id),
    -- foreign keys
    CONSTRAINT stock_transfer_tenant_company_fk
        FOREIGN KEY (tenant_id, company_id)       REFERENCES company (tenant_id, id),
    CONSTRAINT stock_transfer_company_from_depot_fk
        FOREIGN KEY (company_id, from_depot_id)   REFERENCES depot (company_id, id),
    CONSTRAINT stock_transfer_company_to_depot_fk
        FOREIGN KEY (company_id, to_depot_id)     REFERENCES depot (company_id, id),
    CONSTRAINT stock_transfer_tenant_validated_by_fk
        FOREIGN KEY (tenant_id, validated_by)     REFERENCES app_user (tenant_id, id),
    CONSTRAINT stock_transfer_tenant_cancelled_by_fk
        FOREIGN KEY (tenant_id, cancelled_by)     REFERENCES app_user (tenant_id, id),
    -- value checks
    CONSTRAINT stock_transfer_status_ck
        CHECK (status IN ('DRAFT', 'VALIDATED', 'CANCELLED')),
    -- business rules
    CONSTRAINT stock_transfer_depots_differ_ck
        CHECK (from_depot_id <> to_depot_id),
    CONSTRAINT stock_transfer_number_required_ck
        CHECK (status = 'DRAFT' OR number IS NOT NULL),
    CONSTRAINT stock_transfer_validated_at_required_ck
        CHECK (status <> 'VALIDATED' OR validated_at IS NOT NULL),
    CONSTRAINT stock_transfer_cancel_info_required_ck
        CHECK (status <> 'CANCELLED' OR (cancelled_at IS NOT NULL AND cancel_reason IS NOT NULL))
);
CREATE INDEX stock_transfer_tenant_idx ON stock_transfer (tenant_id);
CREATE UNIQUE INDEX stock_transfer_company_number_uq ON stock_transfer (company_id, number)
    WHERE number IS NOT NULL;                    -- legal number unique per company
CREATE INDEX stock_transfer_company_status_idx ON stock_transfer (company_id, status);
CREATE INDEX stock_transfer_company_date_idx ON stock_transfer (company_id, doc_date);
COMMENT ON TABLE stock_transfer IS
    'Transfer of goods from one depot to another of the same company, in one step: at validation each line '
    'creates two stock moves (TRANSFER_OUT from from_depot_id, TRANSFER_IN to to_depot_id). '
    'No amounts, so no currency column.';

-- ---------- stock_transfer_line ----------
CREATE TABLE stock_transfer_line (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id       BIGINT  NOT NULL REFERENCES tenant(id),
    company_id      BIGINT  NOT NULL REFERENCES company(id),
    transfer_id     BIGINT  NOT NULL,
    line_no         INT     NOT NULL,
    product_id      BIGINT  NOT NULL,
    packaging_id    BIGINT,                                         -- NULL = base unit
    lot_id          BIGINT,                                         -- NULL = product not tracked by lot
    quantity        NUMERIC(18,3) NOT NULL,
    qty_base        NUMERIC(18,3) NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by      BIGINT,
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by      BIGINT,
    CONSTRAINT stock_transfer_line_company_id_id_uq UNIQUE (company_id, id),
    CONSTRAINT stock_transfer_line_transfer_line_no_uq UNIQUE (transfer_id, line_no),
    -- foreign keys
    CONSTRAINT stock_transfer_line_tenant_company_fk
        FOREIGN KEY (tenant_id, company_id)       REFERENCES company (tenant_id, id),
    CONSTRAINT stock_transfer_line_company_transfer_fk
        FOREIGN KEY (company_id, transfer_id)     REFERENCES stock_transfer (company_id, id),
    CONSTRAINT stock_transfer_line_company_product_fk
        FOREIGN KEY (company_id, product_id)      REFERENCES product (company_id, id),
    CONSTRAINT stock_transfer_line_company_packaging_fk
        FOREIGN KEY (company_id, packaging_id)    REFERENCES product_packaging (company_id, id),
    CONSTRAINT stock_transfer_line_product_packaging_fk
        FOREIGN KEY (product_id, packaging_id)    REFERENCES product_packaging (product_id, id),
    CONSTRAINT stock_transfer_line_company_lot_fk
        FOREIGN KEY (company_id, lot_id)          REFERENCES stock_lot (company_id, id),
    CONSTRAINT stock_transfer_line_product_lot_fk
        FOREIGN KEY (product_id, lot_id)          REFERENCES stock_lot (product_id, id),
    -- value checks
    CONSTRAINT stock_transfer_line_line_no_ck     CHECK (line_no > 0),
    CONSTRAINT stock_transfer_line_quantity_ck    CHECK (quantity > 0),
    CONSTRAINT stock_transfer_line_qty_base_ck    CHECK (qty_base > 0)
);
CREATE INDEX stock_transfer_line_tenant_idx ON stock_transfer_line (tenant_id);
CREATE INDEX stock_transfer_line_company_product_idx ON stock_transfer_line (company_id, product_id);
COMMENT ON COLUMN stock_transfer_line.qty_base IS
    'quantity x qty_per_package, in the product base unit. This is the value the stock moves use.';

-- ---------- inventory_count ----------
CREATE TABLE inventory_count (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id       BIGINT  NOT NULL REFERENCES tenant(id),
    company_id      BIGINT  NOT NULL REFERENCES company(id),
    kind            TEXT    NOT NULL,                               -- INITIAL (opening stock) / COUNT
    status          TEXT    NOT NULL DEFAULT 'DRAFT',
    number          TEXT,                                           -- assigned at validation (gapless)
    doc_date        DATE    NOT NULL DEFAULT CURRENT_DATE,
    depot_id        BIGINT  NOT NULL,
    notes           TEXT,
    validated_at    TIMESTAMPTZ,
    validated_by    BIGINT,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by      BIGINT,
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by      BIGINT,
    CONSTRAINT inventory_count_company_id_id_uq UNIQUE (company_id, id),
    -- foreign keys
    CONSTRAINT inventory_count_tenant_company_fk
        FOREIGN KEY (tenant_id, company_id)       REFERENCES company (tenant_id, id),
    CONSTRAINT inventory_count_company_depot_fk
        FOREIGN KEY (company_id, depot_id)        REFERENCES depot (company_id, id),
    CONSTRAINT inventory_count_tenant_validated_by_fk
        FOREIGN KEY (tenant_id, validated_by)     REFERENCES app_user (tenant_id, id),
    -- value checks
    CONSTRAINT inventory_count_kind_ck
        CHECK (kind IN ('INITIAL', 'COUNT')),
    CONSTRAINT inventory_count_status_ck
        CHECK (status IN ('DRAFT', 'VALIDATED')),    -- no cancel: a wrong count is corrected by a new count
    -- business rules
    CONSTRAINT inventory_count_number_required_ck
        CHECK (status = 'DRAFT' OR number IS NOT NULL),
    CONSTRAINT inventory_count_validated_at_required_ck
        CHECK (status <> 'VALIDATED' OR validated_at IS NOT NULL)
);
CREATE INDEX inventory_count_tenant_idx ON inventory_count (tenant_id);
CREATE UNIQUE INDEX inventory_count_company_number_uq ON inventory_count (company_id, number)
    WHERE number IS NOT NULL;                    -- legal number unique per company
CREATE INDEX inventory_count_company_status_idx ON inventory_count (company_id, status);
CREATE INDEX inventory_count_company_date_idx ON inventory_count (company_id, doc_date);
COMMENT ON TABLE inventory_count IS
    'Physical stock count of one depot. INITIAL = opening stock entered with its cost when the company starts '
    'using the ERP; COUNT = periodic count. At validation each line with a difference creates one stock move '
    '(INITIAL_IN, ADJUSTMENT_IN or ADJUSTMENT_OUT). Never cancelled: a wrong count is corrected by a new count. '
    'No amounts, so no currency column.';

-- ---------- inventory_count_line ----------
CREATE TABLE inventory_count_line (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id       BIGINT  NOT NULL REFERENCES tenant(id),
    company_id      BIGINT  NOT NULL REFERENCES company(id),
    count_id        BIGINT  NOT NULL,
    line_no         INT     NOT NULL,
    product_id      BIGINT  NOT NULL,
    lot_id          BIGINT,                                         -- NULL = product not tracked by lot
    expected_qty    NUMERIC(18,3) NOT NULL DEFAULT 0,               -- system quantity (base unit)
    counted_qty     NUMERIC(18,3) NOT NULL,                         -- quantity found (base unit)
    difference      NUMERIC(18,3) GENERATED ALWAYS AS (counted_qty - expected_qty) STORED,
    unit_cost       NUMERIC(18,4),
    reason          TEXT,                                           -- why the difference (breakage, theft...)
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by      BIGINT,
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by      BIGINT,
    CONSTRAINT inventory_count_line_company_id_id_uq UNIQUE (company_id, id),
    CONSTRAINT inventory_count_line_count_line_no_uq UNIQUE (count_id, line_no),
    -- foreign keys
    CONSTRAINT inventory_count_line_tenant_company_fk
        FOREIGN KEY (tenant_id, company_id)       REFERENCES company (tenant_id, id),
    CONSTRAINT inventory_count_line_company_count_fk
        FOREIGN KEY (company_id, count_id)        REFERENCES inventory_count (company_id, id),
    CONSTRAINT inventory_count_line_company_product_fk
        FOREIGN KEY (company_id, product_id)      REFERENCES product (company_id, id),
    CONSTRAINT inventory_count_line_company_lot_fk
        FOREIGN KEY (company_id, lot_id)          REFERENCES stock_lot (company_id, id),
    CONSTRAINT inventory_count_line_product_lot_fk
        FOREIGN KEY (product_id, lot_id)          REFERENCES stock_lot (product_id, id),
    -- value checks
    CONSTRAINT inventory_count_line_line_no_ck      CHECK (line_no > 0),
    CONSTRAINT inventory_count_line_counted_qty_ck  CHECK (counted_qty >= 0),
    CONSTRAINT inventory_count_line_unit_cost_ck    CHECK (unit_cost IS NULL OR unit_cost >= 0)
);
CREATE INDEX inventory_count_line_tenant_idx ON inventory_count_line (tenant_id);
CREATE INDEX inventory_count_line_company_product_idx ON inventory_count_line (company_id, product_id);
COMMENT ON COLUMN inventory_count_line.expected_qty IS
    'System quantity (stock_level) of the depot/product/lot, frozen at validation. '
    'For an INITIAL count it is 0: the whole counted quantity is the opening stock.';
COMMENT ON COLUMN inventory_count_line.difference IS
    'Computed by the database (counted_qty - expected_qty), never written by the application. '
    '> 0 creates an ADJUSTMENT_IN (or INITIAL_IN) move, < 0 an ADJUSTMENT_OUT move.';
COMMENT ON COLUMN inventory_count_line.unit_cost IS
    'INITIAL: the opening cost per base unit entered by the user (it starts the CMUP). '
    'COUNT: the CMUP at validation, used to value the adjustment.';

-- ---------- stock_move (ledger, insert-only) ----------
CREATE TABLE stock_move (
    id                   BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id            BIGINT  NOT NULL REFERENCES tenant(id),
    company_id           BIGINT  NOT NULL REFERENCES company(id),
    depot_id             BIGINT  NOT NULL,
    product_id           BIGINT  NOT NULL,
    lot_id               BIGINT,                                    -- NULL = product not tracked by lot
    move_date            TIMESTAMPTZ NOT NULL DEFAULT now(),
    move_type            TEXT    NOT NULL,
    quantity             NUMERIC(18,3) NOT NULL,                    -- signed, base unit: + in, - out
    unit_cost            NUMERIC(18,4) NOT NULL,                    -- per base unit
    -- source: exactly one document line
    sales_line_id        BIGINT,
    purchase_line_id     BIGINT,
    transfer_line_id     BIGINT,
    inventory_line_id    BIGINT,
    reversal_of_move_id  BIGINT,                                    -- set on a correction row
    created_at           TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by           BIGINT,
    CONSTRAINT stock_move_company_id_id_uq UNIQUE (company_id, id),
    CONSTRAINT stock_move_reversal_of_move_uq UNIQUE (reversal_of_move_id),   -- a move is reversed at most once
    -- foreign keys
    CONSTRAINT stock_move_tenant_company_fk
        FOREIGN KEY (tenant_id, company_id)          REFERENCES company (tenant_id, id),
    CONSTRAINT stock_move_company_depot_fk
        FOREIGN KEY (company_id, depot_id)           REFERENCES depot (company_id, id),
    CONSTRAINT stock_move_company_product_fk
        FOREIGN KEY (company_id, product_id)         REFERENCES product (company_id, id),
    CONSTRAINT stock_move_company_lot_fk
        FOREIGN KEY (company_id, lot_id)             REFERENCES stock_lot (company_id, id),
    CONSTRAINT stock_move_product_lot_fk
        FOREIGN KEY (product_id, lot_id)             REFERENCES stock_lot (product_id, id),
    CONSTRAINT stock_move_company_sales_line_fk
        FOREIGN KEY (company_id, sales_line_id)      REFERENCES sales_document_line (company_id, id),
    CONSTRAINT stock_move_company_purchase_line_fk
        FOREIGN KEY (company_id, purchase_line_id)   REFERENCES purchase_document_line (company_id, id),
    CONSTRAINT stock_move_company_transfer_line_fk
        FOREIGN KEY (company_id, transfer_line_id)   REFERENCES stock_transfer_line (company_id, id),
    CONSTRAINT stock_move_company_inventory_line_fk
        FOREIGN KEY (company_id, inventory_line_id)  REFERENCES inventory_count_line (company_id, id),
    CONSTRAINT stock_move_company_reversal_of_fk
        FOREIGN KEY (company_id, reversal_of_move_id) REFERENCES stock_move (company_id, id),
    -- value checks
    CONSTRAINT stock_move_move_type_ck
        CHECK (move_type IN ('PURCHASE_IN', 'PURCHASE_RETURN_OUT', 'SALE_OUT', 'SALE_RETURN_IN',
                             'TRANSFER_OUT', 'TRANSFER_IN', 'ADJUSTMENT_IN', 'ADJUSTMENT_OUT', 'INITIAL_IN')),
    CONSTRAINT stock_move_quantity_ck    CHECK (quantity <> 0),
    CONSTRAINT stock_move_unit_cost_ck   CHECK (unit_cost >= 0),
    -- business rules
    CONSTRAINT stock_move_one_source_ck
        CHECK (num_nonnulls(sales_line_id, purchase_line_id, transfer_line_id, inventory_line_id) = 1),
    CONSTRAINT stock_move_reversal_not_self_ck
        CHECK (reversal_of_move_id IS NULL OR reversal_of_move_id <> id),
    CONSTRAINT stock_move_sign_ck
        CHECK (reversal_of_move_id IS NOT NULL                          -- a reversal has the opposite sign
               OR (move_type IN ('PURCHASE_IN', 'SALE_RETURN_IN', 'TRANSFER_IN', 'ADJUSTMENT_IN', 'INITIAL_IN')
                   AND quantity > 0)
               OR (move_type IN ('PURCHASE_RETURN_OUT', 'SALE_OUT', 'TRANSFER_OUT', 'ADJUSTMENT_OUT')
                   AND quantity < 0))
);
CREATE INDEX stock_move_tenant_idx ON stock_move (tenant_id);
CREATE INDEX stock_move_company_product_depot_date_idx ON stock_move (company_id, product_id, depot_id, move_date);
CREATE INDEX stock_move_company_depot_date_idx ON stock_move (company_id, depot_id, move_date);
CREATE INDEX stock_move_sales_line_idx ON stock_move (sales_line_id)
    WHERE sales_line_id IS NOT NULL;
CREATE INDEX stock_move_purchase_line_idx ON stock_move (purchase_line_id)
    WHERE purchase_line_id IS NOT NULL;
CREATE INDEX stock_move_transfer_line_idx ON stock_move (transfer_line_id)
    WHERE transfer_line_id IS NOT NULL;
CREATE INDEX stock_move_inventory_line_idx ON stock_move (inventory_line_id)
    WHERE inventory_line_id IS NOT NULL;
COMMENT ON TABLE stock_move IS
    'Stock ledger: one row per quantity that enters or leaves a depot. Insert-only (a trigger blocks UPDATE and '
    'DELETE): a mistake is corrected by a reversal row (reversal_of_move_id), never by changing a row. '
    'Only created_at/created_by, no updated_* columns. Every insert updates stock_level through a trigger.';
COMMENT ON COLUMN stock_move.quantity IS
    'Signed quantity in the product base unit: positive for *_IN moves, negative for *_OUT moves '
    '(a reversal row has the opposite sign of the move it reverses).';
COMMENT ON COLUMN stock_move.unit_cost IS
    'Cost per base unit. IN moves: the real cost of the goods (purchase unit cost, opening cost...). '
    'OUT moves: the CMUP (product.cost_price) at the moment of the move.';
COMMENT ON COLUMN stock_move.reversal_of_move_id IS
    'Set on a correction row: the move it cancels. A move can be reversed only once.';

-- ---------- stock_level (balance cache) ----------
CREATE TABLE stock_level (
    id           BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id    BIGINT  NOT NULL REFERENCES tenant(id),
    company_id   BIGINT  NOT NULL REFERENCES company(id),
    depot_id     BIGINT  NOT NULL,
    product_id   BIGINT  NOT NULL,
    lot_id       BIGINT,                                            -- NULL = product not tracked by lot
    quantity     NUMERIC(18,3) NOT NULL DEFAULT 0,                  -- base unit, may be < 0 if the company allows it
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    -- one row per depot + product + lot; NULL lots count as equal, so "no lot" has a single row
    CONSTRAINT stock_level_depot_product_lot_uq UNIQUE NULLS NOT DISTINCT (depot_id, product_id, lot_id),
    -- foreign keys
    CONSTRAINT stock_level_tenant_company_fk
        FOREIGN KEY (tenant_id, company_id)       REFERENCES company (tenant_id, id),
    CONSTRAINT stock_level_company_depot_fk
        FOREIGN KEY (company_id, depot_id)        REFERENCES depot (company_id, id),
    CONSTRAINT stock_level_company_product_fk
        FOREIGN KEY (company_id, product_id)      REFERENCES product (company_id, id),
    CONSTRAINT stock_level_company_lot_fk
        FOREIGN KEY (company_id, lot_id)          REFERENCES stock_lot (company_id, id),
    CONSTRAINT stock_level_product_lot_fk
        FOREIGN KEY (product_id, lot_id)          REFERENCES stock_lot (product_id, id)
);
CREATE INDEX stock_level_tenant_idx ON stock_level (tenant_id);
CREATE INDEX stock_level_company_product_idx ON stock_level (company_id, product_id);   -- stock of a product, all depots
COMMENT ON TABLE stock_level IS
    'Current stock per depot + product + lot. Maintained ONLY by the trigger on stock_move; never written by '
    'the application (Java only reads it). Always equals SUM(stock_move.quantity) for the same key. '
    'No created_by/updated_by: rows are written by the trigger, not by a user.';

-- ============ TRIGGERS ============

-- ---------- stock_move is insert-only ----------
-- Fires before any UPDATE or DELETE of a stock_move row and aborts it. The ledger is history: a wrong move
-- is corrected by inserting a reversal row, so stock_level and the history always stay consistent.
CREATE FUNCTION stock_move_insert_only() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'stock_move is insert-only: correct with a reversal move';
END;
$$;

CREATE TRIGGER stock_move_insert_only
    BEFORE UPDATE OR DELETE ON stock_move
    FOR EACH ROW EXECUTE FUNCTION stock_move_insert_only();

-- ---------- every new stock_move updates stock_level ----------
-- Fires after each inserted stock_move row, in the same transaction:
--   1. adds NEW.quantity to the matching stock_level row (creates it at 0 + quantity if it doesn't exist);
--   2. if the move takes stock out and the result is negative, refuses it unless the company allows
--      negative stock. RAISE aborts the whole transaction: the move, the level change and the document
--      validation are all rolled back together.
--
-- Concurrency: INSERT ... ON CONFLICT DO UPDATE locks the stock_level row it updates until the transaction
-- ends. If two transactions move the same depot/product/lot at the same time (two cashiers selling the last
-- carton), the second one WAITS on that row lock until the first commits or rolls back, then adds its
-- quantity to the committed value. So each transaction checks the real up-to-date quantity, and the check
-- can never be passed twice with the same stock. (If the row does not exist yet, the unique constraint makes
-- the second insert wait the same way.)
-- The application should insert the moves of one document in a stable order (e.g. by product_id, lot_id)
-- so two documents locking the same rows can't deadlock.
CREATE FUNCTION stock_move_apply_level() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
    v_new_quantity          NUMERIC(18,3);
    v_allow_negative_stock  BOOLEAN;
BEGIN
    INSERT INTO stock_level (tenant_id, company_id, depot_id, product_id, lot_id, quantity)
    VALUES (NEW.tenant_id, NEW.company_id, NEW.depot_id, NEW.product_id, NEW.lot_id, NEW.quantity)
    ON CONFLICT ON CONSTRAINT stock_level_depot_product_lot_uq
    DO UPDATE SET quantity   = stock_level.quantity + EXCLUDED.quantity,
                  updated_at = now()
    RETURNING quantity INTO v_new_quantity;

    -- only a move that takes stock out can be refused (an IN move always improves the level)
    IF NEW.quantity < 0 AND v_new_quantity < 0 THEN
        SELECT c.allow_negative_stock INTO v_allow_negative_stock
          FROM company c
         WHERE c.id = NEW.company_id;

        -- company not found / not visible -> treated as "not allowed" (safe default)
        IF NOT COALESCE(v_allow_negative_stock, FALSE) THEN
            RAISE EXCEPTION 'INSUFFICIENT_STOCK'
                USING ERRCODE = 'P0001',
                      DETAIL  = format('depot_id=%s, product_id=%s, lot_id=%s, resulting_quantity=%s',
                                       NEW.depot_id, NEW.product_id,
                                       COALESCE(NEW.lot_id::text, 'NULL'), v_new_quantity);
        END IF;
    END IF;

    RETURN NULL;   -- AFTER trigger: the return value is ignored
END;
$$;

CREATE TRIGGER stock_move_apply_level
    AFTER INSERT ON stock_move
    FOR EACH ROW EXECUTE FUNCTION stock_move_apply_level();

-- ============ ROW-LEVEL SECURITY ============
-- Same policy as V1/V2/V4/V6: no tenant set → no rows visible
DO $$
DECLARE t TEXT;
BEGIN
    FOREACH t IN ARRAY ARRAY['stock_lot', 'stock_transfer', 'stock_transfer_line', 'inventory_count',
                             'inventory_count_line', 'stock_move', 'stock_level'] LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY tenant_isolation ON %I
            USING (tenant_id = current_setting(''app.tenant_id'', true)::bigint)
            WITH CHECK (tenant_id = current_setting(''app.tenant_id'', true)::bigint)', t);
    END LOOP;
END $$;

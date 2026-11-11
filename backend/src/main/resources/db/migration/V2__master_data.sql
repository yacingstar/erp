-- ============ GROUP 2: MASTER DATA ============
-- Every table belongs to ONE company (company_id).
-- UNIQUE (company_id, id) lets child tables use composite foreign keys
-- (company_id, x_id) → a row can never point to a row of another company.

CREATE TABLE tax_rate (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id   BIGINT  NOT NULL REFERENCES tenant(id),
    company_id  BIGINT  NOT NULL REFERENCES company(id),
    code        TEXT    NOT NULL,          -- 'TVA19'
    name        TEXT    NOT NULL,          -- 'TVA 19%'
    rate        NUMERIC(5,2) NOT NULL CHECK (rate >= 0 AND rate <= 100),   -- 19.00
    active      BOOLEAN NOT NULL DEFAULT TRUE,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by  BIGINT,
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by  BIGINT,
    UNIQUE (company_id, id),
    UNIQUE (company_id, code)
);
CREATE INDEX ON tax_rate (tenant_id);

CREATE TABLE unit (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id   BIGINT  NOT NULL REFERENCES tenant(id),
    company_id  BIGINT  NOT NULL REFERENCES company(id),
    code        TEXT    NOT NULL,          -- 'KG'
    name_fr     TEXT    NOT NULL,          -- 'Kilogramme'
    name_ar     TEXT,                      -- 'كيلوغرام'
    active      BOOLEAN NOT NULL DEFAULT TRUE,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by  BIGINT,
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by  BIGINT,
    UNIQUE (company_id, id),
    UNIQUE (company_id, code)
);
CREATE INDEX ON unit (tenant_id);

CREATE TABLE product_family (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id   BIGINT  NOT NULL REFERENCES tenant(id),
    company_id  BIGINT  NOT NULL REFERENCES company(id),
    name        TEXT    NOT NULL,          -- 'Boissons'
    parent_id   BIGINT,                    -- NULL = top-level family
    active      BOOLEAN NOT NULL DEFAULT TRUE,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by  BIGINT,
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by  BIGINT,
    UNIQUE (company_id, id),
    UNIQUE (company_id, name),
    FOREIGN KEY (company_id, parent_id) REFERENCES product_family (company_id, id)
);
CREATE INDEX ON product_family (tenant_id);

CREATE TABLE product (
    id            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id     BIGINT  NOT NULL REFERENCES tenant(id),
    company_id    BIGINT  NOT NULL REFERENCES company(id),
    code          TEXT    NOT NULL,        -- internal reference
    barcode       TEXT,                    -- EAN of the base unit
    name_fr       TEXT    NOT NULL,
    name_ar       TEXT,
    family_id     BIGINT,                  -- NULL = no family
    base_unit_id  BIGINT  NOT NULL,        -- stock is always kept in this unit
    tax_rate_id   BIGINT  NOT NULL,
    cost_price    NUMERIC(18,4) NOT NULL DEFAULT 0 CHECK (cost_price >= 0),   -- CMUP, see comment below
    min_stock     NUMERIC(18,3) NOT NULL DEFAULT 0 CHECK (min_stock >= 0),    -- low-stock alert threshold
    track_lots    BOOLEAN NOT NULL DEFAULT FALSE,
    track_expiry  BOOLEAN NOT NULL DEFAULT FALSE,
    notes         TEXT,
    active        BOOLEAN NOT NULL DEFAULT TRUE,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by    BIGINT,
    updated_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by    BIGINT,
    UNIQUE (company_id, id),
    UNIQUE (company_id, code),
    FOREIGN KEY (company_id, family_id)    REFERENCES product_family (company_id, id),
    FOREIGN KEY (company_id, base_unit_id) REFERENCES unit (company_id, id),
    FOREIGN KEY (company_id, tax_rate_id)  REFERENCES tax_rate (company_id, id)
);
CREATE INDEX ON product (tenant_id);
CREATE INDEX ON product (company_id, name_fr);   -- search by name
CREATE UNIQUE INDEX product_company_barcode_uq ON product (company_id, barcode)
    WHERE barcode IS NOT NULL;                   -- barcode unique per company when present
COMMENT ON COLUMN product.cost_price IS
    'Weighted average cost (CMUP), maintained by the stock module only.';

CREATE TABLE product_packaging (
    id               BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id        BIGINT  NOT NULL REFERENCES tenant(id),
    company_id       BIGINT  NOT NULL REFERENCES company(id),
    product_id       BIGINT  NOT NULL,
    name             TEXT    NOT NULL,     -- 'Carton de 12'
    qty_per_package  NUMERIC(18,3) NOT NULL CHECK (qty_per_package > 0),   -- 12
    barcode          TEXT,                 -- EAN of the package
    active           BOOLEAN NOT NULL DEFAULT TRUE,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by       BIGINT,
    updated_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by       BIGINT,
    UNIQUE (company_id, id),
    UNIQUE (product_id, name),
    FOREIGN KEY (company_id, product_id) REFERENCES product (company_id, id)
);
CREATE INDEX ON product_packaging (tenant_id);
CREATE UNIQUE INDEX product_packaging_company_barcode_uq ON product_packaging (company_id, barcode)
    WHERE barcode IS NOT NULL;                   -- barcode unique per company when present
COMMENT ON COLUMN product_packaging.qty_per_package IS
    'Expressed in the product''s base unit (e.g. 12 bottles per carton).';

CREATE TABLE price_level (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id   BIGINT  NOT NULL REFERENCES tenant(id),
    company_id  BIGINT  NOT NULL REFERENCES company(id),
    name        TEXT    NOT NULL,          -- 'Gros', 'Demi-gros', 'Détail'
    sort_order  INT     NOT NULL DEFAULT 0,
    is_default  BOOLEAN NOT NULL DEFAULT FALSE,
    active      BOOLEAN NOT NULL DEFAULT TRUE,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by  BIGINT,
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by  BIGINT,
    UNIQUE (company_id, id),
    UNIQUE (company_id, name)
);
CREATE INDEX ON price_level (tenant_id);
CREATE UNIQUE INDEX price_level_company_default_uq ON price_level (company_id)
    WHERE is_default;                            -- at most one default level per company

CREATE TABLE product_price (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id       BIGINT  NOT NULL REFERENCES tenant(id),
    company_id      BIGINT  NOT NULL REFERENCES company(id),
    product_id      BIGINT  NOT NULL,
    price_level_id  BIGINT  NOT NULL,
    packaging_id    BIGINT,                -- NULL = price per base unit
    price_ht        NUMERIC(18,4) NOT NULL CHECK (price_ht >= 0),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by      BIGINT,
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by      BIGINT,
    UNIQUE (company_id, id),
    UNIQUE NULLS NOT DISTINCT (product_id, price_level_id, packaging_id),
    FOREIGN KEY (company_id, product_id)     REFERENCES product (company_id, id),
    FOREIGN KEY (company_id, price_level_id) REFERENCES price_level (company_id, id),
    FOREIGN KEY (company_id, packaging_id)   REFERENCES product_packaging (company_id, id)
);
CREATE INDEX ON product_price (tenant_id);
COMMENT ON COLUMN product_price.price_ht IS
    'Prices are stored excluding tax (HT); TTC is always computed, never stored.';

CREATE TABLE customer (
    id                  BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id           BIGINT  NOT NULL REFERENCES tenant(id),
    company_id          BIGINT  NOT NULL REFERENCES company(id),
    code                TEXT    NOT NULL,
    name                TEXT    NOT NULL,
    contact_name        TEXT,
    address             TEXT,
    wilaya              TEXT,
    commune             TEXT,
    phone               TEXT,
    phone2              TEXT,
    email               CITEXT,
    rc                  TEXT,
    nif                 TEXT,
    nis                 TEXT,
    ai                  TEXT,
    tax_regime          TEXT    NOT NULL DEFAULT 'NORMAL' CHECK (tax_regime IN ('NORMAL', 'IFU')),
    tva_exempt          BOOLEAN NOT NULL DEFAULT FALSE,
    price_level_id      BIGINT  NOT NULL,
    credit_limit        NUMERIC(18,2) CHECK (credit_limit >= 0),           -- NULL = no limit
    payment_terms_days  INT     NOT NULL DEFAULT 0 CHECK (payment_terms_days >= 0),
    notes               TEXT,
    active              BOOLEAN NOT NULL DEFAULT TRUE,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by          BIGINT,
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by          BIGINT,
    UNIQUE (company_id, id),
    UNIQUE (company_id, code),
    FOREIGN KEY (company_id, price_level_id) REFERENCES price_level (company_id, id)
);
CREATE INDEX ON customer (tenant_id);
CREATE INDEX ON customer (company_id, name);

CREATE TABLE supplier (
    id                  BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id           BIGINT  NOT NULL REFERENCES tenant(id),
    company_id          BIGINT  NOT NULL REFERENCES company(id),
    code                TEXT    NOT NULL,
    name                TEXT    NOT NULL,
    contact_name        TEXT,
    address             TEXT,
    wilaya              TEXT,
    commune             TEXT,
    phone               TEXT,
    phone2              TEXT,
    email               CITEXT,
    rc                  TEXT,
    nif                 TEXT,
    nis                 TEXT,
    ai                  TEXT,
    payment_terms_days  INT     NOT NULL DEFAULT 0 CHECK (payment_terms_days >= 0),
    notes               TEXT,
    active              BOOLEAN NOT NULL DEFAULT TRUE,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by          BIGINT,
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by          BIGINT,
    UNIQUE (company_id, id),
    UNIQUE (company_id, code)
);
CREATE INDEX ON supplier (tenant_id);
CREATE INDEX ON supplier (company_id, name);

-- ============ ROW-LEVEL SECURITY ============
-- Same policy as V1: no tenant set → no rows visible
DO $$
DECLARE t TEXT;
BEGIN
    FOREACH t IN ARRAY ARRAY['tax_rate', 'unit', 'product_family', 'product', 'product_packaging',
                             'price_level', 'product_price', 'customer', 'supplier'] LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY tenant_isolation ON %I
            USING (tenant_id = current_setting(''app.tenant_id'', true)::bigint)
            WITH CHECK (tenant_id = current_setting(''app.tenant_id'', true)::bigint)', t);
    END LOOP;
END $$;

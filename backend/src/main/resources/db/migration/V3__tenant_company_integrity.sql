-- ============ TENANT / COMPANY INTEGRITY ============
-- Foreign keys ignore Row-Level Security: a plain FK to company(id) only checks that the id exists,
-- even if that company belongs to another tenant. Composite FKs below also compare tenant_id (or
-- company_id), so a row can never point to a row of another tenant / company.
-- V1 and V2 are not touched; the existing simple foreign keys stay.

-- ---------- parent unique keys (targets of the composite FKs) ----------
ALTER TABLE company  ADD CONSTRAINT company_tenant_id_id_uq  UNIQUE (tenant_id, id);
ALTER TABLE app_user ADD CONSTRAINT app_user_tenant_id_id_uq UNIQUE (tenant_id, id);
ALTER TABLE role     ADD CONSTRAINT role_tenant_id_id_uq     UNIQUE (tenant_id, id);
ALTER TABLE depot    ADD CONSTRAINT depot_company_id_id_uq   UNIQUE (company_id, id);

-- ---------- GROUP 1: PLATFORM ----------
ALTER TABLE depot
    ADD CONSTRAINT depot_tenant_company_fk
    FOREIGN KEY (tenant_id, company_id) REFERENCES company (tenant_id, id);

ALTER TABLE user_access
    ADD CONSTRAINT user_access_tenant_user_fk
    FOREIGN KEY (tenant_id, user_id) REFERENCES app_user (tenant_id, id);
ALTER TABLE user_access
    ADD CONSTRAINT user_access_tenant_company_fk
    FOREIGN KEY (tenant_id, company_id) REFERENCES company (tenant_id, id);
ALTER TABLE user_access
    ADD CONSTRAINT user_access_company_depot_fk
    FOREIGN KEY (company_id, depot_id) REFERENCES depot (company_id, id);
ALTER TABLE user_access
    ADD CONSTRAINT user_access_tenant_role_fk
    FOREIGN KEY (tenant_id, role_id) REFERENCES role (tenant_id, id);

ALTER TABLE role_permission
    ADD CONSTRAINT role_permission_tenant_role_fk
    FOREIGN KEY (tenant_id, role_id) REFERENCES role (tenant_id, id);

ALTER TABLE document_sequence
    ADD CONSTRAINT document_sequence_tenant_company_fk
    FOREIGN KEY (tenant_id, company_id) REFERENCES company (tenant_id, id);
ALTER TABLE document_sequence
    ADD CONSTRAINT document_sequence_company_depot_fk
    FOREIGN KEY (company_id, depot_id) REFERENCES depot (company_id, id);

ALTER TABLE audit_log
    ADD CONSTRAINT audit_log_tenant_user_fk
    FOREIGN KEY (tenant_id, user_id) REFERENCES app_user (tenant_id, id);

-- ---------- GROUP 2: MASTER DATA (company must belong to the row's tenant) ----------
ALTER TABLE tax_rate
    ADD CONSTRAINT tax_rate_tenant_company_fk
    FOREIGN KEY (tenant_id, company_id) REFERENCES company (tenant_id, id);
ALTER TABLE unit
    ADD CONSTRAINT unit_tenant_company_fk
    FOREIGN KEY (tenant_id, company_id) REFERENCES company (tenant_id, id);
ALTER TABLE product_family
    ADD CONSTRAINT product_family_tenant_company_fk
    FOREIGN KEY (tenant_id, company_id) REFERENCES company (tenant_id, id);
ALTER TABLE product
    ADD CONSTRAINT product_tenant_company_fk
    FOREIGN KEY (tenant_id, company_id) REFERENCES company (tenant_id, id);
ALTER TABLE product_packaging
    ADD CONSTRAINT product_packaging_tenant_company_fk
    FOREIGN KEY (tenant_id, company_id) REFERENCES company (tenant_id, id);
ALTER TABLE price_level
    ADD CONSTRAINT price_level_tenant_company_fk
    FOREIGN KEY (tenant_id, company_id) REFERENCES company (tenant_id, id);
ALTER TABLE product_price
    ADD CONSTRAINT product_price_tenant_company_fk
    FOREIGN KEY (tenant_id, company_id) REFERENCES company (tenant_id, id);
ALTER TABLE customer
    ADD CONSTRAINT customer_tenant_company_fk
    FOREIGN KEY (tenant_id, company_id) REFERENCES company (tenant_id, id);
ALTER TABLE supplier
    ADD CONSTRAINT supplier_tenant_company_fk
    FOREIGN KEY (tenant_id, company_id) REFERENCES company (tenant_id, id);

-- ---------- packaging must belong to the same product as the price ----------
ALTER TABLE product_packaging
    ADD CONSTRAINT product_packaging_product_id_id_uq UNIQUE (product_id, id);
ALTER TABLE product_price
    ADD CONSTRAINT product_price_product_packaging_fk
    FOREIGN KEY (product_id, packaging_id) REFERENCES product_packaging (product_id, id);

-- ---------- a family can't be its own parent ----------
ALTER TABLE product_family
    ADD CONSTRAINT product_family_parent_not_self_ck
    CHECK (parent_id IS NULL OR parent_id <> id);

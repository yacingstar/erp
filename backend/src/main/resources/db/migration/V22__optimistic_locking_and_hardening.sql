-- ============ OPTIMISTIC LOCKING, ORDER CLOSING, REFUNDS, SETTINGS VIEW, user_access AUDIT (prompt 24) ============
-- 1. version columns: optimistic locking of the rows users edit in a form (draft documents, products + their price
--    grid, customers, suppliers, company settings). The API returns the version, a PUT must send it back; a stale
--    version is refused (409 STALE_VERSION) instead of "the last save wins". Hibernate (@Version) adds 1 at every
--    update of the row and checks the old value in the UPDATE's WHERE.
-- 2. purchase_document.closed_*: the remaining quantity of a partly received ORDER can be closed ("soldée") with a
--    reason; no reception can use the order afterwards.
-- 3. payment_allocation.refunded_payment_id: a refund (payment OUT to a customer / IN from a supplier) is allocated
--    to the advance of an earlier payment (this column) or to a credit note (sales_document_id /
--    purchase_document_id of a CREDIT_NOTE, application rule).
-- 4. user_access gets the 4 audit columns every business table has (report 22 remark 1).
-- 5. New permission platform.settings.view (read company info, depots, stamp duty brackets), granted to the OWNER and
--    MANAGER system roles of every existing tenant (selected by system_code, BLUEPRINT Group 1); new tenants get it
--    from the CLI defaults (platform.access.SystemRole).
-- 6. An index for the audit screen's "user" filter.
-- Runs as the OWNER role (Flyway). V1..V21 are not edited.

-- ============ 1. version columns ============
-- Existing rows start at 0 (DEFAULT). BIGINT: a row can be saved many times; it never wraps.
ALTER TABLE sales_document    ADD COLUMN version BIGINT NOT NULL DEFAULT 0;
ALTER TABLE purchase_document ADD COLUMN version BIGINT NOT NULL DEFAULT 0;
ALTER TABLE stock_transfer    ADD COLUMN version BIGINT NOT NULL DEFAULT 0;
ALTER TABLE inventory_count   ADD COLUMN version BIGINT NOT NULL DEFAULT 0;
ALTER TABLE payment           ADD COLUMN version BIGINT NOT NULL DEFAULT 0;
ALTER TABLE product           ADD COLUMN version BIGINT NOT NULL DEFAULT 0;
ALTER TABLE customer          ADD COLUMN version BIGINT NOT NULL DEFAULT 0;
ALTER TABLE supplier          ADD COLUMN version BIGINT NOT NULL DEFAULT 0;
ALTER TABLE company           ADD COLUMN version BIGINT NOT NULL DEFAULT 0;

COMMENT ON COLUMN sales_document.version IS
    'Optimistic locking (V22): +1 at every change of the row (Hibernate @Version). A PUT must send the version it '
    'read; another value = someone saved in between -> 409 STALE_VERSION.';
COMMENT ON COLUMN purchase_document.version IS 'Optimistic locking (V22), see sales_document.version.';
COMMENT ON COLUMN stock_transfer.version IS 'Optimistic locking (V22), see sales_document.version.';
COMMENT ON COLUMN inventory_count.version IS 'Optimistic locking (V22), see sales_document.version.';
COMMENT ON COLUMN payment.version IS 'Optimistic locking (V22), see sales_document.version.';
COMMENT ON COLUMN product.version IS
    'Optimistic locking (V22), see sales_document.version. Also covers the price grid: saving the grid adds 1 to '
    'the product version and needs the current one.';
COMMENT ON COLUMN customer.version IS 'Optimistic locking (V22), see sales_document.version.';
COMMENT ON COLUMN supplier.version IS 'Optimistic locking (V22), see sales_document.version.';
COMMENT ON COLUMN company.version IS 'Optimistic locking of the company settings form (V22).';

-- ============ 2. closing a partly received order ============
ALTER TABLE purchase_document
    ADD COLUMN closed_at    TIMESTAMPTZ,
    ADD COLUMN closed_by    BIGINT,
    ADD COLUMN close_reason TEXT;
ALTER TABLE purchase_document
    ADD CONSTRAINT purchase_document_tenant_closed_by_fk
        FOREIGN KEY (tenant_id, closed_by) REFERENCES app_user (tenant_id, id),
    -- only a validated ORDER is closed, always with a reason
    ADD CONSTRAINT purchase_document_close_order_only_ck
        CHECK (closed_at IS NULL OR (doc_type = 'ORDER' AND status = 'VALIDATED')),
    ADD CONSTRAINT purchase_document_close_info_required_ck
        CHECK ((closed_at IS NULL) = (close_reason IS NULL));
COMMENT ON COLUMN purchase_document.closed_at IS
    'ORDER only: the remaining quantity was closed ("commande soldée") at this time, with close_reason. The order stays '
    'VALIDATED (what was received stays received); no reception can use it any more (application rule ORDER_CLOSED).';

-- ============ 3. refunds: allocation to the advance of a payment ============
ALTER TABLE payment_allocation
    ADD COLUMN refunded_payment_id BIGINT;
ALTER TABLE payment_allocation
    ADD CONSTRAINT payment_allocation_company_refunded_payment_fk
        FOREIGN KEY (company_id, refunded_payment_id) REFERENCES payment (company_id, id),
    ADD CONSTRAINT payment_allocation_refunded_not_self_ck
        CHECK (refunded_payment_id IS NULL OR refunded_payment_id <> payment_id);
ALTER TABLE payment_allocation DROP CONSTRAINT payment_allocation_one_target_ck;
ALTER TABLE payment_allocation
    ADD CONSTRAINT payment_allocation_one_target_ck
        CHECK (num_nonnulls(sales_document_id, purchase_document_id, opening_balance_id, refunded_payment_id) = 1);
CREATE UNIQUE INDEX payment_allocation_refunded_payment_payment_uq
    ON payment_allocation (refunded_payment_id, payment_id)
    WHERE refunded_payment_id IS NOT NULL;      -- one row per refund + refunded payment; "refunds of a payment" too
COMMENT ON COLUMN payment_allocation.refunded_payment_id IS
    'Refund (payment OUT to a customer, IN from a supplier): the earlier payment whose advance (unallocated part) is '
    'paid back. The other refund target is a credit note (sales_document_id / purchase_document_id of a CREDIT_NOTE). '
    'The application checks the partner, the direction and the amounts (refund <= what is left to refund).';

-- ============ 4. user_access audit columns ============
ALTER TABLE user_access
    ADD COLUMN created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    ADD COLUMN created_by BIGINT,
    ADD COLUMN updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    ADD COLUMN updated_by BIGINT;
COMMENT ON COLUMN user_access.created_at IS
    'Audit columns added by V22 (rows created before got the migration time and no author). Who changed what is also '
    'in audit_log (ACCESS_ADD / ACCESS_UPDATE / ACCESS_REMOVE).';
-- the onboarding CLI (erp_admin) inserts the owner's access: it only needs INSERT, the defaults fill the columns

-- ============ 5. permission platform.settings.view ============
-- Code fixed in Java (platform.Permission.SETTINGS_VIEW). Same NO FORCE / FORCE pattern as V13 (rows of ALL tenants).
ALTER TABLE role NO FORCE ROW LEVEL SECURITY;
ALTER TABLE role_permission NO FORCE ROW LEVEL SECURITY;

INSERT INTO role_permission (tenant_id, role_id, permission)
SELECT r.tenant_id, r.id, 'platform.settings.view'
  FROM role r
 WHERE r.system_code IN ('OWNER', 'MANAGER')
ON CONFLICT (role_id, permission) DO NOTHING;

ALTER TABLE role FORCE ROW LEVEL SECURITY;
ALTER TABLE role_permission FORCE ROW LEVEL SECURITY;

-- ============ 6. audit screen ============
CREATE INDEX audit_log_tenant_user_at_idx ON audit_log (tenant_id, user_id, at);

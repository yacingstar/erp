-- ============ audit_log.company_id (report 24 remark 1, prompt 25 item 0a) ============
-- The audit journal was per TENANT: a Gérant of company A with platform.audit.view also saw company B's rows.
-- From now on each row says which company it belongs to:
--   * company_id = the company of the change: prices, products, customers, imports, company settings, documents,
--     payments, cash sessions (platform.AuditTrail: the user's current company) and user accesses (the access's
--     company);
--   * company_id NULL = a TENANT-level change: users (USER_*), roles (ROLE_*: a role is tenant-wide), the platform's
--     TENANT_UPDATE (CLI).
-- Who sees what (platform.audit.AuditJournal): an owner sees every row; anyone else sees the rows of the companies
-- where one of their roles has platform.audit.view, and the tenant-level rows only if they have platform.audit.view
-- in EVERY active company of the tenant (a user / role change can concern any company).
ALTER TABLE audit_log ADD COLUMN company_id BIGINT;

-- Same rule as every other company reference (CLAUDE.md section 4): a composite FK, so a row can never point to a
-- company of another tenant (foreign keys ignore RLS).
ALTER TABLE audit_log
    ADD CONSTRAINT audit_log_tenant_company_fk
    FOREIGN KEY (tenant_id, company_id) REFERENCES company (tenant_id, id);

CREATE INDEX audit_log_tenant_company_at_idx ON audit_log (tenant_id, company_id, at);

COMMENT ON COLUMN audit_log.company_id IS
    'Company of the change; NULL = tenant-level change (users, roles, tenant). Owners see all rows, others the rows '
    'of the companies where they have platform.audit.view (+ NULL rows only with it in every active company).';

-- ============ BACK-FILL of the existing rows ============
-- audit_log is insert-only (V11 trigger audit_log_insert_only refuses UPDATE for every role): the trigger is switched
-- off for THIS transaction only (Flyway runs the migration in one transaction; nobody else sees it off) to fill the new
-- column of the old rows. Nothing else of an old row changes. Same NO FORCE / FORCE pattern as V13-V22 for a
-- non-superuser owner (FORCE RLS would hide every row without a tenant).
ALTER TABLE audit_log DISABLE TRIGGER audit_log_insert_only;
ALTER TABLE audit_log NO FORCE ROW LEVEL SECURITY;

DO $$
DECLARE
    t TEXT;
BEGIN
    -- rows about a row of a company-scoped table: that row's company
    FOREACH t IN ARRAY ARRAY['product', 'customer', 'supplier', 'sales_document', 'purchase_document',
                             'stock_transfer', 'inventory_count', 'payment', 'cash_session'] LOOP
        EXECUTE format('ALTER TABLE %I NO FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('UPDATE audit_log a SET company_id = x.company_id FROM %I x
                         WHERE a.entity_type = %L AND a.company_id IS NULL
                           AND x.tenant_id = a.tenant_id AND x.id = a.entity_id', t, t);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
    END LOOP;
END $$;

-- the company itself (COMPANY_SETTINGS) and the imports (entity_id = the company, ImportService)
ALTER TABLE company NO FORCE ROW LEVEL SECURITY;
UPDATE audit_log a SET company_id = a.entity_id
  FROM company c
 WHERE a.entity_type IN ('company', 'import') AND a.company_id IS NULL
   AND c.tenant_id = a.tenant_id AND c.id = a.entity_id;
-- user accesses: the companyId written in the row itself (a removed access no longer exists); an access moved from one
-- company to another concerns two companies: it stays tenant-level (NULL)
UPDATE audit_log a SET company_id = (COALESCE(a.new_values, a.old_values) ->> 'companyId')::bigint
  FROM company c
 WHERE a.entity_type = 'user_access' AND a.company_id IS NULL
   AND (a.old_values IS NULL OR a.new_values IS NULL
        OR (a.old_values ->> 'companyId') = (a.new_values ->> 'companyId'))
   AND c.tenant_id = a.tenant_id AND c.id = (COALESCE(a.new_values, a.old_values) ->> 'companyId')::bigint;
ALTER TABLE company FORCE ROW LEVEL SECURITY;

ALTER TABLE audit_log FORCE ROW LEVEL SECURITY;
ALTER TABLE audit_log ENABLE TRIGGER audit_log_insert_only;

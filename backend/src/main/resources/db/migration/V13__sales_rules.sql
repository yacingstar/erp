-- ============ SALES RULES: SYSTEM ROLE CODES, CREDIT OVERRIDE PERMISSION, MAXIMUM DISCOUNT ============
-- 1. role.system_code: a stable code for the ready-made roles (OWNER, MANAGER, CASHIER, STOREKEEPER, SALES), so a
--    later migration can grant a new permission to "the MANAGER role of every tenant" without relying on the role
--    NAME (a name is shown to users and may be renamed one day). Filled for the existing system roles; the
--    onboarding CLI sets it from now on.
-- 2. New permission sales.credit_override, granted to the OWNER and MANAGER system roles of every existing tenant
--    (new tenants get it from the CLI defaults, platform.access.SystemRole).
-- 3. company.max_discount_pct: the highest line / global discount a user WITHOUT sales.price_override may give.
-- Runs as the OWNER role (Flyway). V1..V12 are already applied and are not edited.

-- ============ 1. role.system_code ============
ALTER TABLE role
    ADD COLUMN system_code TEXT;
ALTER TABLE role
    ADD CONSTRAINT role_system_code_ck
    CHECK (system_code IS NULL OR system_code IN ('OWNER', 'MANAGER', 'CASHIER', 'STOREKEEPER', 'SALES'));
ALTER TABLE role
    ADD CONSTRAINT role_system_code_only_system_ck
    CHECK (system_code IS NULL OR is_system);
CREATE UNIQUE INDEX role_tenant_system_code_uq ON role (tenant_id, system_code)
    WHERE system_code IS NOT NULL;               -- one role per system code and tenant
COMMENT ON COLUMN role.system_code IS
    'Stable code of a ready-made role (OWNER, MANAGER, CASHIER, STOREKEEPER, SALES); NULL for custom roles. '
    'Migrations grant new permissions to system roles by this code, never by role.name (a display name).';

-- The backfill below changes rows of ALL tenants. role and role_permission have FORCE ROW LEVEL SECURITY: without a
-- tenant (app.tenant_id) a non-superuser owner would see no row and the UPDATE / INSERT would silently do nothing
-- (a superuser owner, as in dev, ignores RLS anyway). As the table owner, NO FORCE makes RLS skip the owner for the
-- rest of this transaction; FORCE is put back at the end of this file, in the same transaction (Flyway runs a
-- PostgreSQL migration in one transaction, so nobody ever sees the tables without FORCE).
ALTER TABLE role NO FORCE ROW LEVEL SECURITY;
ALTER TABLE role_permission NO FORCE ROW LEVEL SECURITY;

-- Existing system roles, recognized by the names the onboarding CLI gave them (platform.access.SystemRole).
UPDATE role
   SET system_code = CASE name
                         WHEN 'Propriétaire' THEN 'OWNER'
                         WHEN 'Gérant'       THEN 'MANAGER'
                         WHEN 'Caissier'     THEN 'CASHIER'
                         WHEN 'Magasinier'   THEN 'STOREKEEPER'
                         WHEN 'Commercial'   THEN 'SALES'
                     END
 WHERE is_system
   AND system_code IS NULL
   AND name IN ('Propriétaire', 'Gérant', 'Caissier', 'Magasinier', 'Commercial');

-- ============ 2. permission sales.credit_override ============
-- Code fixed in Java (platform.Permission.SALES_CREDIT_OVERRIDE, "Dépasser le plafond de crédit d'un client").
INSERT INTO role_permission (tenant_id, role_id, permission)
SELECT r.tenant_id, r.id, 'sales.credit_override'
  FROM role r
 WHERE r.system_code IN ('OWNER', 'MANAGER')
ON CONFLICT (role_id, permission) DO NOTHING;

ALTER TABLE role FORCE ROW LEVEL SECURITY;
ALTER TABLE role_permission FORCE ROW LEVEL SECURITY;

-- ============ 3. company.max_discount_pct ============
ALTER TABLE company
    ADD COLUMN max_discount_pct NUMERIC(5,2) NOT NULL DEFAULT 0;
ALTER TABLE company
    ADD CONSTRAINT company_max_discount_pct_ck CHECK (max_discount_pct >= 0 AND max_discount_pct <= 100);
COMMENT ON COLUMN company.max_discount_pct IS
    'Company setting. The highest discount % (each line discount and the global discount of a sales document) a '
    'user without the permission sales.price_override may give. 0 (default) = no discount without that permission.';

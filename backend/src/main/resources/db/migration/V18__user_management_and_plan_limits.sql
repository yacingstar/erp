-- ============ USER MANAGEMENT, FORCED PASSWORD CHANGE, PLAN LIMITS (prompt 22) ============
-- 1. app_user.must_change_password: a user created (or whose password was reset) by a manager gets a temporary
--    password; until they choose their own, their session may only call change-password, me and logout.
-- 2. tenant.max_users / tenant.max_depots: limits of the client's plan (NULL = unlimited), enforced by the app.
-- 3. role.active: custom roles are archived, never deleted (master-data rule). System roles always stay active.
-- 4. Platform admin path (erp_admin, CLI): update-tenant changes a few tenant columns under RLS (column-level
--    UPDATE grant, no definer function needed) and writes an audit_log row; list-tenants reads every tenant through
--    the SECURITY DEFINER function platform_list_tenants() (erp_admin's own SELECT on tenant only shows the tenant
--    set in app.tenant_id).
-- Runs as the OWNER role (Flyway). V1..V17 are already applied and are not edited.

-- ============ 1. app_user.must_change_password ============
ALTER TABLE app_user
    ADD COLUMN must_change_password BOOLEAN NOT NULL DEFAULT FALSE;
COMMENT ON COLUMN app_user.must_change_password IS
    'TRUE after a manager created the user or reset their password (temporary password). Login works, but the '
    'session may only call change-password, me and logout until the user chose their own password (then FALSE).';

-- ============ 2. plan limits ============
ALTER TABLE tenant
    ADD COLUMN max_users  INT,
    ADD COLUMN max_depots INT;
ALTER TABLE tenant
    ADD CONSTRAINT tenant_max_users_ck  CHECK (max_users IS NULL OR max_users > 0),
    ADD CONSTRAINT tenant_max_depots_ck CHECK (max_depots IS NULL OR max_depots > 0);
COMMENT ON COLUMN tenant.max_users IS
    'Plan limit: active app_user rows of the tenant. NULL = unlimited. Checked by the app when a user is created or '
    'reactivated (PLAN_LIMIT_REACHED). Set by the platform CLI (onboard-tenant / update-tenant).';
COMMENT ON COLUMN tenant.max_depots IS
    'Plan limit: active depots of ALL the companies of the tenant. NULL = unlimited. Checked by the app when a depot '
    'is created or unarchived (PLAN_LIMIT_REACHED). Set by the platform CLI.';

-- ============ 3. role.active ============
ALTER TABLE role
    ADD COLUMN active BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE role
    ADD CONSTRAINT role_system_always_active_ck CHECK (active OR NOT is_system);
COMMENT ON COLUMN role.active IS
    'FALSE = archived custom role: no longer offered, can''t be given. Only a role nobody uses can be archived '
    '(application rule). System roles are always active.';

-- ============ 4. platform admin path ============
-- update-tenant: the CLI runs SET LOCAL ROLE erp_admin, then set_config('app.tenant_id', <id>, true): the
-- tenant_isolation policy of tenant then shows (and lets erp_admin update) THAT tenant row only. Only these columns.
GRANT UPDATE (subscription_ends_on, status, plan, max_users, max_depots, updated_at) ON tenant TO erp_admin;
-- One audit_log row per CLI change (user_id NULL = the platform operator). audit_log stays insert-only (V11).
GRANT INSERT ON audit_log TO erp_admin;

-- list-tenants: every tenant (erp_admin's own SELECT only shows the current one). SECURITY DEFINER = runs as the
-- owner, which sees every tenant row (superuser in dev; policy owner_login_lookup, V10, for a non-superuser owner).
-- Only tenant columns: the CLI counts users / depots of each tenant itself, as erp_admin under RLS.
CREATE FUNCTION platform_list_tenants()
RETURNS TABLE (id                   bigint,
               name                 text,
               plan                 text,
               status               text,
               subscription_ends_on date,
               max_users            int,
               max_depots           int)
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
    SELECT t.id, t.name, t.plan, t.status, t.subscription_ends_on, t.max_users, t.max_depots
      FROM tenant t
     ORDER BY t.id
$$;
COMMENT ON FUNCTION platform_list_tenants() IS
    'All tenants (id, name, plan, status, subscription end, limits) for the platform CLI list-tenants. '
    'SECURITY DEFINER. EXECUTE: erp_admin only.';

REVOKE ALL ON FUNCTION platform_list_tenants() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION platform_list_tenants() TO erp_admin;

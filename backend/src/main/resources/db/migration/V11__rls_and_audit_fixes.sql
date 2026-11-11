-- ============ RLS FOR POOLED CONNECTIONS + audit_log INSERT-ONLY ============
-- 1. Every tenant_isolation policy now reads the tenant with NULLIF(current_setting('app.tenant_id', true), '').
--    Why: the app sets the tenant with set_config('app.tenant_id', '<id>', true), which is TRANSACTION-local.
--    After that transaction ends, the setting does not go back to "missing" (NULL): it stays defined on the
--    connection with the value '' (empty string). A pooled connection reused later without a tenant then made
--    every policy fail with "invalid input syntax for type bigint". NULLIF turns '' into NULL, so
--    "tenant_id = NULL" is never true: no tenant → no rows, without an error.
-- 2. audit_log becomes insert-only, like the ledgers (stock_move, treasury_movement).
-- V1..V10 are already applied and are not edited.

-- ============ 1. tenant_isolation POLICIES ============
-- The list of policies comes from the catalog (pg_policies), not from a hard-coded table list, so no table can
-- be forgotten. For each policy:
--   * the column is read from the OLD expression ("tenant_id" on business tables, "id" on tenant);
--   * anything unexpected (other expression, other command, restrictive policy, specific roles, WITH CHECK
--     different from USING) stops the migration instead of being silently changed;
--   * ALTER POLICY (not DROP + CREATE) keeps the command (ALL), roles (PUBLIC) and PERMISSIVE flag untouched;
--   * WITH CHECK is set only where it existed before (tenant has USING only, as in V1: for an ALL policy
--     without WITH CHECK, PostgreSQL uses the USING expression for new rows too).
-- The owner_login_lookup policies (V10) have another name and are not touched.
DO $$
DECLARE
    v_old_pattern CONSTANT text :=
        '^\((\w+) = \(current_setting\(''app\.tenant_id''::text, true\)\)::bigint\)$';
    r        record;
    v_col    text;
    v_expr   text;
    v_count  int := 0;
BEGIN
    FOR r IN
        SELECT p.tablename, p.permissive, p.roles, p.cmd, p.qual, p.with_check
          FROM pg_policies p
         WHERE p.schemaname = current_schema()
           AND p.policyname = 'tenant_isolation'
         ORDER BY p.tablename
    LOOP
        v_col := (regexp_match(r.qual, v_old_pattern))[1];

        IF v_col IS NULL
           OR r.cmd <> 'ALL'
           OR r.permissive <> 'PERMISSIVE'
           OR r.roles <> ARRAY['public']::name[]
           OR (r.with_check IS NOT NULL AND r.with_check <> r.qual) THEN
            RAISE EXCEPTION 'tenant_isolation policy on % is not in the expected V1 form (qual=%, with_check=%, cmd=%)',
                r.tablename, r.qual, r.with_check, r.cmd;
        END IF;

        v_expr := format('%I = NULLIF(current_setting(%L, true), %L)::bigint', v_col, 'app.tenant_id', '');

        IF r.with_check IS NULL THEN
            EXECUTE format('ALTER POLICY tenant_isolation ON %I USING (%s)', r.tablename, v_expr);
        ELSE
            EXECUTE format('ALTER POLICY tenant_isolation ON %I USING (%s) WITH CHECK (%s)',
                           r.tablename, v_expr, v_expr);
        END IF;
        v_count := v_count + 1;
    END LOOP;

    IF v_count = 0 THEN
        RAISE EXCEPTION 'no tenant_isolation policy found in schema %', current_schema();
    END IF;

    -- Safety checks after the change:
    -- a) no policy of the schema still casts current_setting('app.tenant_id') without NULLIF;
    IF EXISTS (SELECT 1
                 FROM pg_policies p
                WHERE p.schemaname = current_schema()
                  AND (   (p.qual       LIKE '%current_setting(''app.tenant_id''%' AND p.qual       NOT LIKE '%NULLIF%')
                       OR (p.with_check LIKE '%current_setting(''app.tenant_id''%' AND p.with_check NOT LIKE '%NULLIF%'))) THEN
        RAISE EXCEPTION 'a policy still uses current_setting(''app.tenant_id'') without NULLIF';
    END IF;

    -- b) every table with RLS enabled still has its tenant_isolation policy.
    IF EXISTS (SELECT 1
                 FROM pg_class c
                WHERE c.relnamespace = current_schema()::regnamespace
                  AND c.relrowsecurity
                  AND NOT EXISTS (SELECT 1 FROM pg_policies p
                                   WHERE p.schemaname = current_schema()
                                     AND p.tablename  = c.relname
                                     AND p.policyname = 'tenant_isolation')) THEN
        RAISE EXCEPTION 'a table with row level security has no tenant_isolation policy';
    END IF;

    RAISE NOTICE 'tenant_isolation policies updated: %', v_count;
END $$;

-- ============ 2. audit_log IS INSERT-ONLY ============
-- An audit log is history: if the app could change or delete its rows, it would prove nothing.
-- Two locks, like the ledgers: no UPDATE/DELETE privilege for erp_app, and a trigger that refuses UPDATE/DELETE
-- for everybody else (including the owner role, except by dropping the trigger on purpose).
-- TRUNCATE was never granted to erp_app (V10).
REVOKE UPDATE, DELETE ON audit_log FROM erp_app;

CREATE FUNCTION audit_log_insert_only() RETURNS trigger
LANGUAGE plpgsql
SET search_path = public, pg_temp
AS $$
BEGIN
    RAISE EXCEPTION 'audit_log is insert-only: audit rows are never changed or deleted';
END;
$$;
-- New functions are executable by PUBLIC by default; a trigger function is never called directly.
REVOKE ALL ON FUNCTION audit_log_insert_only() FROM PUBLIC;

CREATE TRIGGER audit_log_insert_only
    BEFORE UPDATE OR DELETE ON audit_log
    FOR EACH ROW EXECUTE FUNCTION audit_log_insert_only();

COMMENT ON TABLE audit_log IS
    'Important changes (user, time, record, old -> new values as JSONB). Insert-only: no UPDATE/DELETE privilege '
    'for erp_app and a trigger (audit_log_insert_only) refuses UPDATE/DELETE for every role.';

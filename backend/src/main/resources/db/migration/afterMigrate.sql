-- ============ FLYWAY CALLBACK: erp_app PASSWORD ============
-- Not a versioned migration: Flyway runs this file after EVERY migrate (so at every application start),
-- as the owner role. It (re)sets the LOGIN password of erp_app from the placeholder erp_app_password,
-- which Spring fills from the environment variable ERP_APP_DB_PASSWORD (see application.yaml).
-- Result: no password is stored in git, and changing the password = change the variable + restart.
-- Callbacks are not recorded in flyway_schema_history and have no checksum.
-- The password must not contain a single quote ('): it is pasted into an SQL string literal.
-- (Flyway does not replace placeholders inside dollar-quoted $tag$...$tag$ strings, so that trick is not used.)
DO $do$
DECLARE
    v_password text := '${erp_app_password}';
BEGIN
    IF v_password = '' THEN
        RAISE EXCEPTION 'erp_app password is empty: set ERP_APP_DB_PASSWORD';
    END IF;
    EXECUTE format('ALTER ROLE erp_app WITH LOGIN PASSWORD %L', v_password);
END
$do$;

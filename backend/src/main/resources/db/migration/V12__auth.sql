-- ============ AUTH: LOGIN LOCKOUT, SESSIONS, PLATFORM ADMIN PATH ============
-- 1. app_user: failed_login_count + locked_until (5 wrong passwords -> locked 15 minutes).
-- 2. auth_find_user is replaced: it also returns subscription_ends_on, failed_login_count, locked_until.
-- 3. auth_record_login_result(user, success): updates the lockout counters and last_login_at.
-- 4. Spring Session JDBC tables (HTTP sessions stored in PostgreSQL).
-- 5. Platform admin path for the onboarding CLI: role erp_admin + platform_create_tenant().
-- Runs as the OWNER role (Flyway). V1..V11 are already applied and are not edited.

-- ============ 1. LOCKOUT COLUMNS ============
ALTER TABLE app_user
    ADD COLUMN failed_login_count INT NOT NULL DEFAULT 0,
    ADD COLUMN locked_until       TIMESTAMPTZ;
ALTER TABLE app_user
    ADD CONSTRAINT app_user_failed_login_count_ck CHECK (failed_login_count >= 0);
COMMENT ON COLUMN app_user.failed_login_count IS
    'Wrong passwords in a row since the last successful login or the last lock. Reset to 0 when it reaches 5 '
    '(the account is then locked) and on a successful login. Written only by auth_record_login_result().';
COMMENT ON COLUMN app_user.locked_until IS
    'Login refused until this time (even with the right password). NULL or in the past = not locked.';

-- ============ 2. auth_find_user (replaced) ============
-- The result type changes, so CREATE OR REPLACE is not possible: drop and create again (same security rules).
DROP FUNCTION auth_find_user(text);

CREATE FUNCTION auth_find_user(p_login text)
RETURNS TABLE (user_id              bigint,
               tenant_id            bigint,
               password_hash        text,
               user_active          boolean,
               tenant_status        text,
               subscription_ends_on date,
               failed_login_count   int,
               locked_until         timestamptz)
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
    SELECT u.id, u.tenant_id, u.password_hash, u.active, t.status,
           t.subscription_ends_on, u.failed_login_count, u.locked_until
      FROM app_user u
      JOIN tenant t ON t.id = u.tenant_id
     WHERE u.phone = p_login
        OR u.email = p_login::citext                           -- citext: email match ignores case
$$;
COMMENT ON FUNCTION auth_find_user(text) IS
    'Login lookup by phone or email, before the tenant is known. Runs as the owner (SECURITY DEFINER), '
    'returns only what the login needs: id, tenant, password hash, user active flag, tenant status and '
    'subscription end, lockout counters. EXECUTE: erp_app only.';

REVOKE ALL ON FUNCTION auth_find_user(text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION auth_find_user(text) TO erp_app;

-- ============ 3. auth_record_login_result ============
-- Called by the login code after the password check, still before the tenant is known (so RLS would hide the
-- row from erp_app): SECURITY DEFINER, like auth_find_user.
--   success: failed_login_count = 0, locked_until = NULL, last_login_at = now()
--   failure: failed_login_count + 1; when it reaches 5: locked_until = now() + 15 minutes and the count goes
--            back to 0 (so after the lock the user has 5 new tries).
-- One UPDATE statement: the row lock makes concurrent wrong passwords count one after the other (no lost update).
-- updated_at / updated_by are NOT changed: this is login bookkeeping, not an edit of the user.
-- The application does not call it while the account is locked (a locked account is refused before).
CREATE FUNCTION auth_record_login_result(p_user_id bigint, p_success boolean)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
BEGIN
    IF p_success THEN
        UPDATE app_user
           SET failed_login_count = 0,
               locked_until       = NULL,
               last_login_at      = now()
         WHERE id = p_user_id;
    ELSE
        UPDATE app_user
           SET failed_login_count = CASE WHEN failed_login_count + 1 >= 5 THEN 0
                                         ELSE failed_login_count + 1 END,
               locked_until       = CASE WHEN failed_login_count + 1 >= 5 THEN now() + interval '15 minutes'
                                         ELSE locked_until END
         WHERE id = p_user_id;
    END IF;
END;
$$;
COMMENT ON FUNCTION auth_record_login_result(bigint, boolean) IS
    'Records a login result: success resets the lockout counters and sets last_login_at; the 5th failure in a row '
    'locks the account for 15 minutes. SECURITY DEFINER (used before the tenant is known). EXECUTE: erp_app only.';

REVOKE ALL ON FUNCTION auth_record_login_result(bigint, boolean) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION auth_record_login_result(bigint, boolean) TO erp_app;

-- Same reason as owner_login_lookup (V10): the policies are FORCEd, so they also apply to the owner. A superuser
-- owner (dev) ignores them, but a non-superuser owner (production) could not UPDATE any app_user row without a
-- tenant. This policy lets the OWNER role (never used by the app) update app_user for auth_record_login_result.
CREATE POLICY owner_login_update ON app_user FOR UPDATE TO CURRENT_USER USING (true) WITH CHECK (true);

-- ============ 4. SPRING SESSION JDBC TABLES ============
-- Copied from the official schema of the Spring Session version in use
-- (spring-session-jdbc 4.1.1, org/springframework/session/jdbc/schema-postgresql.sql), unchanged.
-- Spring Boot must not create them itself: spring.session.jdbc.initialize-schema = never (application.yaml).
--
-- NO tenant_id and NO Row-Level Security, on purpose:
--   * a session is looked up by its id BEFORE the tenant is known: the session is what tells the app who the
--     user (and so the tenant) is. With RLS on the tenant, the app could never read it;
--   * the cleanup job (every minute) deletes expired sessions of all tenants at once;
--   * sessions are not tenant business data: they hold the logged-in user (ids, permissions) and the CSRF/security
--     context, and they expire after 2 hours of inactivity.
-- The audit columns (created_by...) are not added either: the table belongs to Spring Session, its own columns
-- already record creation and last access times.
CREATE TABLE SPRING_SESSION (
	PRIMARY_ID CHAR(36) NOT NULL,
	SESSION_ID CHAR(36) NOT NULL,
	CREATION_TIME BIGINT NOT NULL,
	LAST_ACCESS_TIME BIGINT NOT NULL,
	MAX_INACTIVE_INTERVAL INT NOT NULL,
	EXPIRY_TIME BIGINT NOT NULL,
	PRINCIPAL_NAME VARCHAR(100),
	CONSTRAINT SPRING_SESSION_PK PRIMARY KEY (PRIMARY_ID)
);

CREATE UNIQUE INDEX SPRING_SESSION_IX1 ON SPRING_SESSION (SESSION_ID);
CREATE INDEX SPRING_SESSION_IX2 ON SPRING_SESSION (EXPIRY_TIME);
CREATE INDEX SPRING_SESSION_IX3 ON SPRING_SESSION (PRINCIPAL_NAME);

CREATE TABLE SPRING_SESSION_ATTRIBUTES (
	SESSION_PRIMARY_ID CHAR(36) NOT NULL,
	ATTRIBUTE_NAME VARCHAR(200) NOT NULL,
	ATTRIBUTE_BYTES BYTEA NOT NULL,
	CONSTRAINT SPRING_SESSION_ATTRIBUTES_PK PRIMARY KEY (SESSION_PRIMARY_ID, ATTRIBUTE_NAME),
	CONSTRAINT SPRING_SESSION_ATTRIBUTES_FK FOREIGN KEY (SESSION_PRIMARY_ID) REFERENCES SPRING_SESSION(PRIMARY_ID) ON DELETE CASCADE
);

COMMENT ON TABLE spring_session IS
    'HTTP sessions (Spring Session JDBC). No tenant_id / RLS on purpose: read by session id before the tenant is '
    'known, cleaned up for all tenants at once; not business data. See V12.';
COMMENT ON TABLE spring_session_attributes IS
    'Attributes of an HTTP session (serialized Java objects, e.g. the security context). See spring_session.';

-- The ALTER DEFAULT PRIVILEGES of V10 already gives these 4 privileges to erp_app; written here too so the
-- grant is visible where the tables are created. Never TRUNCATE.
GRANT SELECT, INSERT, UPDATE, DELETE ON spring_session, spring_session_attributes TO erp_app;

-- ============ 5. PLATFORM ADMIN PATH (onboarding CLI) ============
-- The onboarding CLI creates a tenant and its first data. erp_app cannot (no INSERT on tenant, on purpose), and
-- it must also work in production where the owner role is NOT a superuser (FORCE RLS applies to it).
--
-- Solution:
--   * erp_admin: a NOLOGIN role, NOSUPERUSER and NOBYPASSRLS. Nobody logs in as erp_admin: the CLI logs in as
--     the OWNER role (the credentials Flyway already uses on the server) and immediately runs
--     SET ROLE erp_admin, so the whole onboarding transaction runs with erp_admin's small rights only
--     (SELECT + INSERT on the tables it fills; no UPDATE, DELETE, TRUNCATE, DDL).
--   * platform_create_tenant(): the ONLY way for erp_admin to create a tenant. SECURITY DEFINER (runs as the
--     owner), inserts the tenant row, then sets app.tenant_id = the new id for the rest of the caller's
--     transaction (transaction-local). From there, the normal tenant_isolation policies let erp_admin insert the
--     company, depot, users, roles... of THAT tenant, exactly like the app does for its own tenant.
--   * No BYPASSRLS anywhere: RLS stays on for the whole onboarding. A CREATEROLE (non-superuser) owner can create
--     erp_admin (only a superuser, or a BYPASSRLS role, can create a BYPASSRLS role).
--   * No new password: erp_admin is NOLOGIN; only who already holds the owner credentials can use it.

-- ---------- role ----------
DO $$
DECLARE
    v_role pg_roles%ROWTYPE;
BEGIN
    SELECT * INTO v_role FROM pg_roles WHERE rolname = 'erp_admin';
    IF NOT FOUND THEN
        CREATE ROLE erp_admin NOLOGIN NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE NOREPLICATION;
    ELSIF v_role.rolcanlogin OR v_role.rolsuper OR v_role.rolbypassrls OR v_role.rolcreatedb
          OR v_role.rolcreaterole OR v_role.rolreplication THEN
        RAISE EXCEPTION 'role erp_admin already exists with unsafe attributes '
                        '(it must be NOLOGIN NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE NOREPLICATION)';
    END IF;
END $$;
COMMENT ON ROLE erp_admin IS
    'Platform admin rights for the onboarding CLI. NOLOGIN: the CLI connects as the owner role and runs '
    'SET ROLE erp_admin. No superuser, no BYPASSRLS: RLS applies. Creates tenants only via platform_create_tenant().';

-- The owner role may switch to erp_admin (SET TRUE) but does not inherit its rights (INHERIT FALSE: it does not
-- need them). A superuser can SET ROLE to any role anyway; in production this grant is what allows it.
GRANT erp_admin TO CURRENT_USER WITH INHERIT FALSE, SET TRUE;

-- ---------- grants: only what onboarding inserts ----------
GRANT USAGE ON SCHEMA public TO erp_admin;
GRANT SELECT ON tenant TO erp_admin;                           -- its own new tenant only (RLS)
GRANT SELECT, INSERT ON company, depot, app_user, role, role_permission, user_access, document_sequence,
                        tax_rate, unit, price_level, customer, treasury_account
   TO erp_admin;

-- ---------- tenant creation ----------
CREATE FUNCTION platform_create_tenant(p_name text, p_subscription_ends_on date, p_plan text DEFAULT 'STANDARD')
RETURNS bigint
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_id bigint;
BEGIN
    IF p_name IS NULL OR btrim(p_name) = '' THEN
        RAISE EXCEPTION 'tenant name is required';
    END IF;
    IF p_subscription_ends_on IS NULL THEN
        RAISE EXCEPTION 'subscription end date is required';
    END IF;

    INSERT INTO tenant (name, plan, subscription_ends_on)
    VALUES (btrim(p_name), COALESCE(p_plan, 'STANDARD'), p_subscription_ends_on)
    RETURNING id INTO v_id;

    -- true = transaction-local: the caller's transaction now works as the new tenant; gone at COMMIT/ROLLBACK.
    PERFORM set_config('app.tenant_id', v_id::text, true);
    RETURN v_id;
END;
$$;
COMMENT ON FUNCTION platform_create_tenant(text, date, text) IS
    'Creates a tenant and sets app.tenant_id to it for the rest of the current transaction. SECURITY DEFINER. '
    'EXECUTE: erp_admin only (onboarding CLI).';

REVOKE ALL ON FUNCTION platform_create_tenant(text, date, text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION platform_create_tenant(text, date, text) TO erp_admin;

-- A non-superuser owner is subject to the FORCEd tenant_isolation policy on tenant, whose check (id = current
-- tenant) can't pass for a row that does not exist yet. This INSERT-only policy for the OWNER role lets
-- platform_create_tenant() insert it. (RETURNING id is allowed by owner_login_lookup, V10.)
CREATE POLICY platform_create_tenant ON tenant FOR INSERT TO CURRENT_USER WITH CHECK (true);

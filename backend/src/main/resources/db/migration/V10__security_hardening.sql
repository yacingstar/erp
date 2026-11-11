-- ============ SECURITY HARDENING ============
-- Implements the "Pending hardening" list of BLUEPRINT.md:
--   1. a dedicated application role erp_app (no superuser, RLS enforced) and its grants;
--   2. stock_move_apply_level runs as the owner (SECURITY DEFINER) so it can write stock_level;
--   3. reversal check triggers on the two ledgers (stock_move, treasury_movement);
--   4. allocations of a payment can never exceed the payment amount;
--   5. a SECURITY DEFINER login lookup (auth_find_user), usable before the tenant is known.
-- This migration runs as the OWNER role (the one Flyway uses, "erp" in dev). The app connects as erp_app.
-- erp_app's LOGIN password is NOT set here: the Flyway callback afterMigrate.sql sets it at every start from
-- the placeholder erp_app_password (= environment variable ERP_APP_DB_PASSWORD), so no password is in git.

-- ============ 1. APPLICATION ROLE ============
-- Roles are global to the PostgreSQL server (not per database), so the role may already exist
-- (another database on the same server, or created by ops). Create it only if missing; if it exists,
-- refuse to continue when it has dangerous attributes.
DO $$
DECLARE
    v_role pg_roles%ROWTYPE;
BEGIN
    SELECT * INTO v_role FROM pg_roles WHERE rolname = 'erp_app';
    IF NOT FOUND THEN
        CREATE ROLE erp_app LOGIN NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE NOREPLICATION;
    ELSIF v_role.rolsuper OR v_role.rolbypassrls OR v_role.rolcreatedb OR v_role.rolcreaterole
          OR v_role.rolreplication THEN
        RAISE EXCEPTION 'role erp_app already exists with unsafe attributes '
                        '(it must be NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE NOREPLICATION)';
    END IF;
END $$;
COMMENT ON ROLE erp_app IS
    'Role used by the Spring Boot application. No superuser, no BYPASSRLS: Row-Level Security always applies. '
    'Its password is set by the Flyway callback afterMigrate.sql from ERP_APP_DB_PASSWORD.';

-- ============ 2. GRANTS ============
-- Standard grant on business tables: SELECT, INSERT, UPDATE, DELETE. Never TRUNCATE (TRUNCATE ignores RLS
-- and row triggers, so it would empty a table for all tenants and bypass the ledger triggers), never
-- REFERENCES / TRIGGER.
GRANT USAGE ON SCHEMA public TO erp_app;
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO erp_app;

-- exceptions
-- Flyway's own history table: no access at all.
REVOKE ALL ON TABLE ${flyway:defaultSchema}.${flyway:table} FROM erp_app;
-- tenant: platform table (plan, subscription, status). The app may read its own tenant row, but changing
-- it or creating tenants is the platform admin's job (see Pending hardening).
REVOKE INSERT, UPDATE, DELETE ON tenant FROM erp_app;
-- stock_level: written ONLY by the stock_move trigger (SECURITY DEFINER function below). The app only reads it.
REVOKE INSERT, UPDATE, DELETE ON stock_level FROM erp_app;
-- ledgers: insert-only. The triggers already block UPDATE/DELETE; no privilege is a second lock on the door.
REVOKE UPDATE, DELETE ON stock_move, treasury_movement FROM erp_app;

-- Identity columns (GENERATED ALWAYS AS IDENTITY) need no grant on their sequence: PostgreSQL takes the next
-- value internally when the row is inserted, with the INSERT privilege on the table only.

-- Future tables created by this owner role (later migrations) get the same standard grant automatically.
-- Exceptions like stock_level (read-only) or ledgers (insert-only) must still be REVOKEd by hand in the
-- migration that creates them.
ALTER DEFAULT PRIVILEGES IN SCHEMA public
    GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO erp_app;

-- ============ 3. stock_move_apply_level RUNS AS THE OWNER ============
-- erp_app cannot write stock_level, but the trigger function must. SECURITY DEFINER = the function runs
-- with the rights of its owner (the role that created it in V7), not of the caller.
-- SET search_path = public, pg_temp: a definer function must not look up tables/functions in a schema the
-- caller controls (otherwise a caller could create a fake "stock_level" and trick the function).
-- RLS still applies inside the function if the owner is not a superuser (the policies are FORCEd): the move
-- row has already passed the RLS check of stock_move, so its tenant_id is the current tenant.
ALTER FUNCTION stock_move_apply_level() SECURITY DEFINER SET search_path = public, pg_temp;
REVOKE ALL ON FUNCTION stock_move_apply_level() FROM PUBLIC;   -- only used as a trigger, never called directly

-- ============ 4. REVERSAL CHECKS ON THE LEDGERS ============
-- A reversal row cancels an original row. It must point to an existing row of the same company that is not
-- itself a reversal, on the same place (depot/product/lot or treasury account), with the exact opposite
-- quantity / amount. "Reversed at most once" is already the UNIQUE constraint on reversal_of_*.
-- No lock is needed on the original: the ledgers are insert-only, so the original can never change.
-- These functions run as the caller (SECURITY INVOKER): the original row is in the same company, so it is
-- visible to the caller under RLS.

-- ---------- stock_move ----------
CREATE FUNCTION stock_move_check_reversal() RETURNS trigger
LANGUAGE plpgsql
SET search_path = public, pg_temp
AS $$
DECLARE
    v_original stock_move%ROWTYPE;
BEGIN
    IF NEW.reversal_of_move_id IS NULL THEN
        RETURN NEW;                                             -- normal move: nothing to check
    END IF;

    SELECT * INTO v_original
      FROM stock_move m
     WHERE m.id = NEW.reversal_of_move_id
       AND m.company_id = NEW.company_id;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'INVALID_REVERSAL'
            USING ERRCODE = 'P0001',
                  DETAIL  = format('original stock_move %s not found', NEW.reversal_of_move_id);
    END IF;

    IF v_original.reversal_of_move_id IS NOT NULL THEN
        RAISE EXCEPTION 'INVALID_REVERSAL'
            USING ERRCODE = 'P0001',
                  DETAIL  = format('stock_move %s is itself a reversal and cannot be reversed', v_original.id);
    END IF;

    IF NEW.depot_id   <> v_original.depot_id
       OR NEW.product_id <> v_original.product_id
       OR NEW.lot_id IS DISTINCT FROM v_original.lot_id THEN
        RAISE EXCEPTION 'INVALID_REVERSAL'
            USING ERRCODE = 'P0001',
                  DETAIL  = format('a reversal must have the same depot, product and lot as stock_move %s',
                                   v_original.id);
    END IF;

    IF NEW.quantity <> -v_original.quantity THEN
        RAISE EXCEPTION 'INVALID_REVERSAL'
            USING ERRCODE = 'P0001',
                  DETAIL  = format('reversal quantity must be %s (opposite of stock_move %s), got %s',
                                   -v_original.quantity, v_original.id, NEW.quantity);
    END IF;

    RETURN NEW;
END;
$$;

CREATE TRIGGER stock_move_check_reversal
    BEFORE INSERT ON stock_move
    FOR EACH ROW EXECUTE FUNCTION stock_move_check_reversal();

-- ---------- treasury_movement ----------
CREATE FUNCTION treasury_movement_check_reversal() RETURNS trigger
LANGUAGE plpgsql
SET search_path = public, pg_temp
AS $$
DECLARE
    v_original treasury_movement%ROWTYPE;
BEGIN
    IF NEW.reversal_of_movement_id IS NULL THEN
        RETURN NEW;                                             -- normal movement: nothing to check
    END IF;

    SELECT * INTO v_original
      FROM treasury_movement tm
     WHERE tm.id = NEW.reversal_of_movement_id
       AND tm.company_id = NEW.company_id;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'INVALID_REVERSAL'
            USING ERRCODE = 'P0001',
                  DETAIL  = format('original treasury_movement %s not found', NEW.reversal_of_movement_id);
    END IF;

    IF v_original.reversal_of_movement_id IS NOT NULL THEN
        RAISE EXCEPTION 'INVALID_REVERSAL'
            USING ERRCODE = 'P0001',
                  DETAIL  = format('treasury_movement %s is itself a reversal and cannot be reversed',
                                   v_original.id);
    END IF;

    IF NEW.treasury_account_id <> v_original.treasury_account_id THEN
        RAISE EXCEPTION 'INVALID_REVERSAL'
            USING ERRCODE = 'P0001',
                  DETAIL  = format('a reversal must be on the same treasury account as treasury_movement %s',
                                   v_original.id);
    END IF;

    IF NEW.amount <> -v_original.amount THEN
        RAISE EXCEPTION 'INVALID_REVERSAL'
            USING ERRCODE = 'P0001',
                  DETAIL  = format('reversal amount must be %s (opposite of treasury_movement %s), got %s',
                                   -v_original.amount, v_original.id, NEW.amount);
    END IF;

    RETURN NEW;
END;
$$;

CREATE TRIGGER treasury_movement_check_reversal
    BEFORE INSERT ON treasury_movement
    FOR EACH ROW EXECUTE FUNCTION treasury_movement_check_reversal();

-- ============ 5. ALLOCATIONS NEVER EXCEED THE PAYMENT ============
-- SUM(payment_allocation.amount) of a payment <= payment.amount, checked on both sides:
--   * when an allocation is inserted or its amount / payment changes;
--   * when the payment amount is lowered.
-- Concurrency: the allocation trigger locks the payment row (SELECT ... FOR UPDATE) and an UPDATE of the
-- payment locks it too. Two transactions working on the same payment therefore run one after the other; the
-- second one waits, then (READ COMMITTED, the default) its SUM sees the rows the first one committed.
-- "Never exceed the invoice remaining" is NOT checked here: it stays an application rule.

CREATE FUNCTION payment_allocation_check_total() RETURNS trigger
LANGUAGE plpgsql
SET search_path = public, pg_temp
AS $$
DECLARE
    v_payment_amount NUMERIC(18,2);
    v_allocated      NUMERIC(18,2);
BEGIN
    SELECT p.amount INTO v_payment_amount
      FROM payment p
     WHERE p.id = NEW.payment_id
       AND p.company_id = NEW.company_id
       FOR UPDATE;                                              -- serializes allocations of the same payment

    IF NOT FOUND THEN
        RETURN NEW;                                             -- the foreign key reports the missing payment
    END IF;

    -- the other allocations of this payment (NEW.id is already set: identity values exist in BEFORE triggers)
    SELECT COALESCE(SUM(a.amount), 0) INTO v_allocated
      FROM payment_allocation a
     WHERE a.payment_id = NEW.payment_id
       AND a.id <> NEW.id;

    IF v_allocated + NEW.amount > v_payment_amount THEN
        RAISE EXCEPTION 'ALLOCATION_EXCEEDS_PAYMENT'
            USING ERRCODE = 'P0001',
                  DETAIL  = format('payment_id=%s, payment amount=%s, already allocated=%s, new allocation=%s',
                                   NEW.payment_id, v_payment_amount, v_allocated, NEW.amount);
    END IF;

    RETURN NEW;
END;
$$;

CREATE TRIGGER payment_allocation_check_total
    BEFORE INSERT OR UPDATE OF payment_id, amount ON payment_allocation
    FOR EACH ROW EXECUTE FUNCTION payment_allocation_check_total();

CREATE FUNCTION payment_check_allocated() RETURNS trigger
LANGUAGE plpgsql
SET search_path = public, pg_temp
AS $$
DECLARE
    v_allocated NUMERIC(18,2);
BEGIN
    SELECT COALESCE(SUM(a.amount), 0) INTO v_allocated
      FROM payment_allocation a
     WHERE a.payment_id = NEW.id;

    IF v_allocated > NEW.amount THEN
        RAISE EXCEPTION 'ALLOCATION_EXCEEDS_PAYMENT'
            USING ERRCODE = 'P0001',
                  DETAIL  = format('payment_id=%s, new amount=%s is below the allocated total %s',
                                   NEW.id, NEW.amount, v_allocated);
    END IF;

    RETURN NEW;
END;
$$;

CREATE TRIGGER payment_check_allocated
    BEFORE UPDATE OF amount ON payment
    FOR EACH ROW
    WHEN (NEW.amount < OLD.amount)                              -- only a lower amount can break the rule
    EXECUTE FUNCTION payment_check_allocated();

COMMENT ON TABLE payment_allocation IS
    'Splits a payment over the invoices (or the opening balance) it pays: one payment can pay several invoices, '
    'and an invoice can be paid by several payments. The database guarantees that the allocations of a payment '
    'never exceed its amount (triggers payment_allocation_check_total / payment_check_allocated). The application '
    'checks that the target is a validated INVOICE of the same partner (sales for a customer, purchase for a '
    'supplier) and that the allocations never exceed the invoice remaining. The unallocated part of a payment '
    'is an advance.';

-- ============ 6. LOGIN LOOKUP ============
-- At login the tenant is not known yet, so app.tenant_id is not set and RLS hides every app_user row.
-- auth_find_user runs as the owner (SECURITY DEFINER) and returns only what the login needs.
-- Phone and email are unique system-wide (V1), so at most one user matches.
-- The application normalizes the phone (e.g. '+213550123456') before calling it.
CREATE FUNCTION auth_find_user(p_login text)
RETURNS TABLE (user_id       bigint,
               tenant_id     bigint,
               password_hash text,
               user_active   boolean,
               tenant_status text)
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
    SELECT u.id, u.tenant_id, u.password_hash, u.active, t.status
      FROM app_user u
      JOIN tenant t ON t.id = u.tenant_id
     WHERE u.phone = p_login
        OR u.email = p_login::citext                           -- citext: email match ignores case
$$;
COMMENT ON FUNCTION auth_find_user(text) IS
    'Login lookup by phone or email, before the tenant is known. Runs as the owner (SECURITY DEFINER), '
    'returns only id, tenant, password hash, user active flag and tenant status. EXECUTE: erp_app only.';

-- Functions are executable by PUBLIC (everyone) by default: remove that, then allow erp_app only.
REVOKE ALL ON FUNCTION auth_find_user(text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION auth_find_user(text) TO erp_app;

-- The policies are FORCEd, so they apply to the owner as well. A superuser owner (dev) ignores them, but a
-- non-superuser owner (possible in production) would see no rows here without a tenant. These SELECT-only
-- policies let the OWNER role (the role running this migration; the app never connects with it) read
-- app_user and tenant across tenants, which is what auth_find_user needs. erp_app is not concerned.
CREATE POLICY owner_login_lookup ON app_user FOR SELECT TO CURRENT_USER USING (true);
CREATE POLICY owner_login_lookup ON tenant   FOR SELECT TO CURRENT_USER USING (true);

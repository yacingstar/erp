-- ============ LEDGER REVERSAL INTEGRITY (hardening sweep, prompt 24) ============
-- V10 checks that a reversal row points to an original of the same company, on the same place (depot / product / lot,
-- or treasury account), with the exact opposite quantity / amount. Two holes stayed open (BLUEPRINT Pending hardening):
--   1. a reversal could carry another move_type / kind or another source (e.g. a "SALE_OUT" reversed by an
--      "ADJUSTMENT_IN" pointing to another document line): the history would then lie about what was cancelled;
--   2. the two legs of an account-to-account transfer (transfer_counterpart_id) were not checked at all.
-- Both rules now live in the database, in the existing BEFORE INSERT trigger functions (CREATE OR REPLACE keeps the
-- triggers, the owner and the REVOKE of V10). The Java ledgers (stock.StockLedger, payments.treasury.TreasuryLedger)
-- already write rows that follow them; these checks are the last guard.
-- The functions run as the caller (SECURITY INVOKER, like V10): the original / counterpart row is in the same company,
-- so it is visible under RLS. Fixed search_path. Runs as the OWNER role (Flyway). V1..V19 are not edited.

-- ---------- stock_move ----------
CREATE OR REPLACE FUNCTION stock_move_check_reversal() RETURNS trigger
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

    -- new in V20: the reversal tells the same story as the original (same kind of move, same document line)
    IF NEW.move_type <> v_original.move_type THEN
        RAISE EXCEPTION 'INVALID_REVERSAL'
            USING ERRCODE = 'P0001',
                  DETAIL  = format('a reversal must keep the move_type %s of stock_move %s, got %s',
                                   v_original.move_type, v_original.id, NEW.move_type);
    END IF;

    IF NEW.sales_line_id     IS DISTINCT FROM v_original.sales_line_id
       OR NEW.purchase_line_id  IS DISTINCT FROM v_original.purchase_line_id
       OR NEW.transfer_line_id  IS DISTINCT FROM v_original.transfer_line_id
       OR NEW.inventory_line_id IS DISTINCT FROM v_original.inventory_line_id THEN
        RAISE EXCEPTION 'INVALID_REVERSAL'
            USING ERRCODE = 'P0001',
                  DETAIL  = format('a reversal must keep the source document line of stock_move %s', v_original.id);
    END IF;

    RETURN NEW;
END;
$$;

-- ---------- treasury_movement ----------
-- Reversal (reversal_of_movement_id set): as V10 + same kind + same payment_id + no transfer_counterpart_id (the
-- reversal of a transfer is two reversal rows, one per leg; they are not a new transfer).
-- Transfer leg (transfer_counterpart_id set, on the SECOND leg inserted, pointing to the first - V9):
--   * not a reversal, and the first leg is not a reversal nor already linked to another leg;
--   * one TRANSFER_OUT and one TRANSFER_IN (in either order), and only these two kinds carry a counterpart;
--   * opposite amounts (out -X, in +X), on two DIFFERENT accounts of the same company.
CREATE OR REPLACE FUNCTION treasury_movement_check_reversal() RETURNS trigger
LANGUAGE plpgsql
SET search_path = public, pg_temp
AS $$
DECLARE
    v_original    treasury_movement%ROWTYPE;
    v_counterpart treasury_movement%ROWTYPE;
BEGIN
    -- ---------- transfer legs ----------
    IF NEW.transfer_counterpart_id IS NOT NULL THEN
        IF NEW.reversal_of_movement_id IS NOT NULL THEN
            RAISE EXCEPTION 'INVALID_TRANSFER'
                USING ERRCODE = 'P0001',
                      DETAIL  = 'a reversal row cannot be a transfer leg (transfer_counterpart_id must be NULL)';
        END IF;

        SELECT * INTO v_counterpart
          FROM treasury_movement tm
         WHERE tm.id = NEW.transfer_counterpart_id
           AND tm.company_id = NEW.company_id;

        IF NOT FOUND THEN
            RAISE EXCEPTION 'INVALID_TRANSFER'
                USING ERRCODE = 'P0001',
                      DETAIL  = format('transfer counterpart %s not found', NEW.transfer_counterpart_id);
        END IF;

        IF v_counterpart.reversal_of_movement_id IS NOT NULL OR v_counterpart.transfer_counterpart_id IS NOT NULL THEN
            RAISE EXCEPTION 'INVALID_TRANSFER'
                USING ERRCODE = 'P0001',
                      DETAIL  = format('treasury_movement %s is a reversal or already the second leg of a transfer',
                                       v_counterpart.id);
        END IF;

        IF NOT ((NEW.kind = 'TRANSFER_OUT' AND v_counterpart.kind = 'TRANSFER_IN')
                OR (NEW.kind = 'TRANSFER_IN' AND v_counterpart.kind = 'TRANSFER_OUT')) THEN
            RAISE EXCEPTION 'INVALID_TRANSFER'
                USING ERRCODE = 'P0001',
                      DETAIL  = format('transfer legs must be one TRANSFER_OUT and one TRANSFER_IN, got %s and %s',
                                       NEW.kind, v_counterpart.kind);
        END IF;

        IF NEW.amount <> -v_counterpart.amount THEN
            RAISE EXCEPTION 'INVALID_TRANSFER'
                USING ERRCODE = 'P0001',
                      DETAIL  = format('transfer legs must have opposite amounts: %s and %s',
                                       v_counterpart.amount, NEW.amount);
        END IF;

        IF NEW.treasury_account_id = v_counterpart.treasury_account_id THEN
            RAISE EXCEPTION 'INVALID_TRANSFER'
                USING ERRCODE = 'P0001',
                      DETAIL  = format('transfer legs must be on two different accounts (both on account %s)',
                                       NEW.treasury_account_id);
        END IF;
    END IF;

    IF NEW.reversal_of_movement_id IS NULL THEN
        RETURN NEW;                                             -- normal movement: nothing more to check
    END IF;

    -- ---------- reversals ----------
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

    -- new in V20: same kind and same source (payment)
    IF NEW.kind <> v_original.kind THEN
        RAISE EXCEPTION 'INVALID_REVERSAL'
            USING ERRCODE = 'P0001',
                  DETAIL  = format('a reversal must keep the kind %s of treasury_movement %s, got %s',
                                   v_original.kind, v_original.id, NEW.kind);
    END IF;

    IF NEW.payment_id IS DISTINCT FROM v_original.payment_id THEN
        RAISE EXCEPTION 'INVALID_REVERSAL'
            USING ERRCODE = 'P0001',
                  DETAIL  = format('a reversal must keep the payment of treasury_movement %s', v_original.id);
    END IF;

    RETURN NEW;
END;
$$;

-- CREATE OR REPLACE keeps the privileges of V10; written again so the rule "REVOKE EXECUTE FROM PUBLIC" is visible.
REVOKE ALL ON FUNCTION stock_move_check_reversal() FROM PUBLIC;
REVOKE ALL ON FUNCTION treasury_movement_check_reversal() FROM PUBLIC;

COMMENT ON FUNCTION stock_move_check_reversal() IS
    'BEFORE INSERT on stock_move: a reversal row must point to a non-reversal original of the same company with the '
    'same depot, product, lot, move_type and source line, and the opposite quantity (V10 + V20). INVALID_REVERSAL.';
COMMENT ON FUNCTION treasury_movement_check_reversal() IS
    'BEFORE INSERT on treasury_movement: a reversal keeps the account, kind and payment of its original with the '
    'opposite amount (INVALID_REVERSAL); a transfer leg is one TRANSFER_OUT + one TRANSFER_IN, opposite amounts, two '
    'different accounts (INVALID_TRANSFER) (V10 + V20).';

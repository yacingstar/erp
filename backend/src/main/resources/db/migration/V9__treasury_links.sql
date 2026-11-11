-- ============ TREASURY LINKS (small fixes from the V8 review) ============
-- V8 is already applied and is not edited; these changes come in a new migration.
-- treasury_movement is insert-only, but that rule is a trigger on row UPDATE/DELETE: adding columns with
-- ALTER TABLE is a schema change, not a row change, so it is allowed. Existing rows get NULL.

-- ---------- cash_session: free notes ----------
ALTER TABLE cash_session
    ADD COLUMN notes TEXT;
COMMENT ON COLUMN cash_session.notes IS
    'Free text written by the cashier or the manager (e.g. why there is a difference at closing).';

-- ---------- treasury_movement -> cash_session ----------
ALTER TABLE treasury_movement
    ADD COLUMN cash_session_id BIGINT;
ALTER TABLE treasury_movement
    ADD CONSTRAINT treasury_movement_company_cash_session_fk
    FOREIGN KEY (company_id, cash_session_id) REFERENCES cash_session (company_id, id);
CREATE INDEX treasury_movement_cash_session_idx ON treasury_movement (cash_session_id)
    WHERE cash_session_id IS NOT NULL;           -- movements of a cash session (to compute expected_amount)
COMMENT ON COLUMN treasury_movement.cash_session_id IS
    'The cash session open on the account when the movement was made (cash boxes only; NULL otherwise). '
    'Lets the application compute cash_session.expected_amount from the session''s own movements.';

-- ---------- treasury_movement: the two legs of a transfer ----------
ALTER TABLE treasury_movement
    ADD COLUMN transfer_counterpart_id BIGINT;
ALTER TABLE treasury_movement
    ADD CONSTRAINT treasury_movement_company_transfer_counterpart_fk
    FOREIGN KEY (company_id, transfer_counterpart_id) REFERENCES treasury_movement (company_id, id);
ALTER TABLE treasury_movement
    ADD CONSTRAINT treasury_movement_transfer_counterpart_uq UNIQUE (transfer_counterpart_id);
ALTER TABLE treasury_movement
    ADD CONSTRAINT treasury_movement_transfer_counterpart_not_self_ck
    CHECK (transfer_counterpart_id IS NULL OR transfer_counterpart_id <> id);
COMMENT ON COLUMN treasury_movement.transfer_counterpart_id IS
    'Links the TRANSFER_OUT and TRANSFER_IN legs of one account-to-account transfer. '
    'The table is insert-only, so the link is set on the SECOND leg inserted, pointing to the first one '
    '(the first leg keeps NULL). A leg can be the counterpart of at most one other leg (UNIQUE).';

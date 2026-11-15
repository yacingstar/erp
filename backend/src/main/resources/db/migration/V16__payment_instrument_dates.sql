-- ============ PAYMENTS: CHEQUE / TRAITE LIFE CYCLE DATES (prompt 20) ============
-- V8 is already applied and is not edited. V8 stores when a cheque / traite BOUNCED (bounced_at) but not when it
-- was DEPOSITED at the bank or CLEARED (money received). The portfolio lists ("deposited on ...", the remittance of
-- one day) and the history of a cheque need both; they are written by the application at the step itself.
-- Existing rows get NULL (no cheque has been deposited through the application before this migration).

ALTER TABLE payment
    ADD COLUMN deposited_at TIMESTAMPTZ,
    ADD COLUMN deposited_by BIGINT,
    ADD COLUMN cleared_at   TIMESTAMPTZ,
    ADD COLUMN cleared_by   BIGINT;

ALTER TABLE payment
    ADD CONSTRAINT payment_tenant_deposited_by_fk
        FOREIGN KEY (tenant_id, deposited_by) REFERENCES app_user (tenant_id, id),
    ADD CONSTRAINT payment_tenant_cleared_by_fk
        FOREIGN KEY (tenant_id, cleared_by)   REFERENCES app_user (tenant_id, id),
    -- only cheques / traites are deposited or cleared
    ADD CONSTRAINT payment_instrument_dates_ck
        CHECK (method IN ('CHEQUE', 'TRAITE') OR (deposited_at IS NULL AND cleared_at IS NULL));

COMMENT ON COLUMN payment.deposited_at IS
    'CHEQUE / TRAITE received (direction IN): when it was given to the bank (instrument_status DEPOSITED); '
    'treasury_account_id is then the BANK / CCP account it was deposited on. NULL before.';
COMMENT ON COLUMN payment.cleared_at IS
    'CHEQUE / TRAITE: when the money really moved (instrument_status CLEARED): the PAYMENT_IN / PAYMENT_OUT '
    'treasury_movement is created at that moment. NULL before.';

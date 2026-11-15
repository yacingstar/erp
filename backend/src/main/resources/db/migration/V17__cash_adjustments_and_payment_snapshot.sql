-- ============ CASH BOX = REAL CASH, PAYMENT PARTNER SNAPSHOT (prompt 21) ============
-- V16 is already applied (payment instrument dates) and is not edited.
--
-- 1. Cash adjustments. A cash box balance (sum of its treasury_movement rows) must equal the cash really in the box.
--    When a session opens with another amount than the balance, the application writes an OTHER_IN / OTHER_OUT
--    "Écart de caisse (ouverture)"; when it closes with a difference, an "Écart de caisse (clôture)". The session
--    points to these two rows so that:
--      expected_amount = opening_amount + the session's movements EXCEPT these two adjustments
--    (the opening adjustment is already inside opening_amount; the closing one is the difference itself).
--    Sessions opened before this migration have no adjustment: their expected amount is unchanged.
--
-- 2. Payment partner snapshot. At validation the customer / supplier data printed on the receipt (name, address,
--    wilaya, RC, NIF, NIS, AI) is copied onto the payment, like the sales / purchase document snapshot: a later
--    change of the customer never changes a printed receipt. Validated (and cancelled) payments made before this
--    migration get the CURRENT partner data (the same data their receipt printed until now).

-- ---------- 1. cash_session -> its two adjustment movements ----------
ALTER TABLE cash_session
    ADD COLUMN opening_movement_id BIGINT,
    ADD COLUMN closing_movement_id BIGINT;

ALTER TABLE cash_session
    ADD CONSTRAINT cash_session_company_opening_movement_fk
        FOREIGN KEY (company_id, opening_movement_id) REFERENCES treasury_movement (company_id, id),
    ADD CONSTRAINT cash_session_company_closing_movement_fk
        FOREIGN KEY (company_id, closing_movement_id) REFERENCES treasury_movement (company_id, id),
    ADD CONSTRAINT cash_session_opening_movement_uq UNIQUE (opening_movement_id),
    ADD CONSTRAINT cash_session_closing_movement_uq UNIQUE (closing_movement_id),
    -- the closing adjustment exists only once the session is closed
    ADD CONSTRAINT cash_session_closing_movement_closed_ck
        CHECK (closing_movement_id IS NULL OR status = 'CLOSED');

COMMENT ON COLUMN cash_session.opening_movement_id IS
    'OTHER_IN / OTHER_OUT "Écart de caisse (ouverture)": opening_amount - the box balance when the session opened. '
    'NULL when the opening amount was the balance. Not part of expected_amount (already in opening_amount).';
COMMENT ON COLUMN cash_session.closing_movement_id IS
    'OTHER_IN / OTHER_OUT "Écart de caisse (clôture)" = difference (counted - expected), written at closing so the '
    'box balance equals the counted cash. NULL when there was no difference.';

-- ---------- 2. payment partner snapshot ----------
ALTER TABLE payment
    ADD COLUMN partner_name    TEXT,
    ADD COLUMN partner_address TEXT,
    ADD COLUMN partner_wilaya  TEXT,
    ADD COLUMN partner_rc      TEXT,
    ADD COLUMN partner_nif     TEXT,
    ADD COLUMN partner_nis     TEXT,
    ADD COLUMN partner_ai      TEXT;

-- The back-fill reads customer / supplier and writes payment for ALL tenants. These tables have FORCE ROW LEVEL
-- SECURITY: without a tenant a non-superuser owner would see no row. Same solution as V13 / V14: NO FORCE for this
-- transaction only, FORCE again below (Flyway runs a PostgreSQL migration in ONE transaction).
ALTER TABLE payment NO FORCE ROW LEVEL SECURITY;
ALTER TABLE customer NO FORCE ROW LEVEL SECURITY;
ALTER TABLE supplier NO FORCE ROW LEVEL SECURITY;

UPDATE payment p
   SET partner_name = c.name, partner_address = c.address, partner_wilaya = c.wilaya, partner_rc = c.rc,
       partner_nif = c.nif, partner_nis = c.nis, partner_ai = c.ai
  FROM customer c
 WHERE c.company_id = p.company_id AND c.id = p.customer_id
   AND p.status <> 'DRAFT' AND p.partner_name IS NULL;

UPDATE payment p
   SET partner_name = s.name, partner_address = s.address, partner_wilaya = s.wilaya, partner_rc = s.rc,
       partner_nif = s.nif, partner_nis = s.nis, partner_ai = s.ai
  FROM supplier s
 WHERE s.company_id = p.company_id AND s.id = p.supplier_id
   AND p.status <> 'DRAFT' AND p.partner_name IS NULL;

ALTER TABLE payment FORCE ROW LEVEL SECURITY;
ALTER TABLE customer FORCE ROW LEVEL SECURITY;
ALTER TABLE supplier FORCE ROW LEVEL SECURITY;

-- every validated (or cancelled, so once validated) payment has its snapshot
ALTER TABLE payment
    ADD CONSTRAINT payment_partner_snapshot_required_ck
    CHECK (status = 'DRAFT' OR partner_name IS NOT NULL);

COMMENT ON COLUMN payment.partner_name IS
    'Snapshot of the customer (IN) / supplier (OUT) at validation: name, address, wilaya, RC, NIF, NIS, AI. '
    'Printed on the receipt; never changed afterwards.';

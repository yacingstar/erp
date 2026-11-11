-- ============ SALES: CURRENCY AND SELF-REFERENCE CHECKS ============
-- V4 is already applied and is not edited; these changes come in a new migration.

-- ---------- document currency ----------
ALTER TABLE sales_document
    ADD COLUMN currency CHAR(3) NOT NULL DEFAULT 'DZD';
ALTER TABLE sales_document
    ADD CONSTRAINT sales_document_currency_ck CHECK (currency ~ '^[A-Z]{3}$');
COMMENT ON COLUMN sales_document.currency IS
    'Document currency; all amounts of the document and its lines are in this currency.';

-- ---------- a row can't be its own source ----------
ALTER TABLE sales_document
    ADD CONSTRAINT sales_document_source_not_self_ck
    CHECK (source_document_id IS NULL OR source_document_id <> id);

ALTER TABLE sales_document_line
    ADD CONSTRAINT sales_document_line_source_not_self_ck
    CHECK (source_line_id IS NULL OR source_line_id <> id);

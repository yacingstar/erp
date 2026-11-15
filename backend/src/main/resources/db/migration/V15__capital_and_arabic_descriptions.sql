-- ============ CAPITAL SOCIAL AND ARABIC LINE DESCRIPTIONS ============
-- 1. company.capital_social: the share capital, printed in the header of our documents ("Capital social : ... DA")
--    when it is set (a mention of the invoice decree, report 18 remark 1). NULL = not printed.
-- 2. sales_document_line.description_ar / purchase_document_line.description_ar: the product's Arabic name, a
--    snapshot like description (French name). Set when the line is saved and taken again at validation (lines
--    copied from another document's line keep that line's snapshot). Documents printed in Arabic use it, falling back
--    to the French description when it is NULL. Lines validated before V15 have NULL (no back-fill: they keep
--    printing the French name).
-- Runs as the OWNER role (Flyway). V1..V14 are already applied and are not edited. No new table, no new function:
-- the existing grants (V10, table level) and RLS policies cover the new columns.

ALTER TABLE company
    ADD COLUMN capital_social NUMERIC(18, 2);
ALTER TABLE company
    ADD CONSTRAINT company_capital_social_ck CHECK (capital_social IS NULL OR capital_social >= 0);
COMMENT ON COLUMN company.capital_social IS
    'Share capital (capital social) in the company currency, printed on the documents when not NULL.';

ALTER TABLE sales_document_line
    ADD COLUMN description_ar TEXT;
COMMENT ON COLUMN sales_document_line.description_ar IS
    'Snapshot of the product''s Arabic name (taken again at validation); Arabic documents print it, else description.';

ALTER TABLE purchase_document_line
    ADD COLUMN description_ar TEXT;
COMMENT ON COLUMN purchase_document_line.description_ar IS
    'Snapshot of the product''s Arabic name (taken again at validation); Arabic documents print it, else description.';

-- ============ PRINTING (LOGO, DOCUMENT LANGUAGE) AND SALES FIXES ============
-- 1. sales_document.company_tax_regime: OUR company's tax regime (NORMAL / IFU), copied at validation (like
--    purchase_document.company_tax_regime). It tells whether TVA applied to a validated document and is printed
--    (IFU mention). Back-filled for the documents already validated or cancelled, from their company.
-- 2. company.logo + company.logo_content_type: the logo printed on the documents (PNG or JPEG, at most 500 KB,
--    checked by the application). Stored in the database so backups keep it and every server sees it.
-- 3. company.document_language: the default language of the printed documents (FR, AR, BILINGUAL).
-- Runs as the OWNER role (Flyway). V1..V13 are already applied and are not edited.

-- ============ 1. sales_document.company_tax_regime ============
ALTER TABLE sales_document
    ADD COLUMN company_tax_regime TEXT;
ALTER TABLE sales_document
    ADD CONSTRAINT sales_document_company_tax_regime_ck
    CHECK (company_tax_regime IS NULL OR company_tax_regime IN ('NORMAL', 'IFU'));
COMMENT ON COLUMN sales_document.company_tax_regime IS
    'Our company''s tax regime (NORMAL / IFU) copied at validation; NULL on drafts (they follow the current one). '
    'IFU = the document charges no TVA. Rows validated before V14 were back-filled with the regime the company had '
    'when V14 ran.';

-- The back-fill reads company and writes sales_document for ALL tenants. Both tables have FORCE ROW LEVEL
-- SECURITY: without a tenant (app.tenant_id) a non-superuser owner (production) would see no row and update nothing
-- (a superuser owner, as in dev, ignores RLS anyway). Same solution as V13: NO FORCE for this transaction only, FORCE
-- again below (Flyway runs a PostgreSQL migration in ONE transaction, nobody sees the tables without FORCE).
ALTER TABLE sales_document NO FORCE ROW LEVEL SECURITY;
ALTER TABLE company NO FORCE ROW LEVEL SECURITY;

UPDATE sales_document d
   SET company_tax_regime = c.tax_regime
  FROM company c
 WHERE c.id = d.company_id
   AND d.status <> 'DRAFT'
   AND d.company_tax_regime IS NULL;

ALTER TABLE sales_document FORCE ROW LEVEL SECURITY;
ALTER TABLE company FORCE ROW LEVEL SECURITY;

-- every validated (or cancelled, so once validated) document has its snapshot
ALTER TABLE sales_document
    ADD CONSTRAINT sales_document_company_tax_regime_required_ck
    CHECK (status = 'DRAFT' OR company_tax_regime IS NOT NULL);

-- ============ 2. company logo ============
ALTER TABLE company
    ADD COLUMN logo              BYTEA,
    ADD COLUMN logo_content_type TEXT;
ALTER TABLE company
    ADD CONSTRAINT company_logo_content_type_ck
    CHECK (logo_content_type IS NULL OR logo_content_type IN ('image/png', 'image/jpeg'));
ALTER TABLE company
    ADD CONSTRAINT company_logo_both_ck
    CHECK ((logo IS NULL) = (logo_content_type IS NULL));
-- 500 KB = the application limit; the database keeps a safety net
ALTER TABLE company
    ADD CONSTRAINT company_logo_size_ck
    CHECK (logo IS NULL OR octet_length(logo) <= 512000);
COMMENT ON COLUMN company.logo IS
    'Logo printed on the documents: PNG or JPEG (checked by its first bytes), at most 500 KB. NULL = no logo.';

-- ============ 3. company.document_language ============
ALTER TABLE company
    ADD COLUMN document_language TEXT NOT NULL DEFAULT 'FR';
ALTER TABLE company
    ADD CONSTRAINT company_document_language_ck CHECK (document_language IN ('FR', 'AR', 'BILINGUAL'));
COMMENT ON COLUMN company.document_language IS
    'Company setting: default language of the printed documents (FR, AR = Arabic right-to-left, BILINGUAL = both '
    'labels). A print request may ask for another one (?lang=).';

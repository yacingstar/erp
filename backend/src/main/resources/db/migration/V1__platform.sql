-- ============ GROUP 1: PLATFORM ============

CREATE EXTENSION IF NOT EXISTS citext;   -- case-insensitive text, for emails

CREATE TABLE tenant (
    id                    BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name                  TEXT        NOT NULL,
    plan                  TEXT        NOT NULL DEFAULT 'STANDARD',
    subscription_ends_on  DATE        NOT NULL,
    status                TEXT        NOT NULL DEFAULT 'ACTIVE'
                          CHECK (status IN ('ACTIVE', 'SUSPENDED', 'CLOSED')),
    created_at            TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at            TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE company (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id   BIGINT  NOT NULL REFERENCES tenant(id),
    legal_name  TEXT    NOT NULL,          -- raison sociale
    trade_name  TEXT,                      -- nom commercial
    legal_form  TEXT,                      -- SARL, EURL, SPA...
    address     TEXT,
    wilaya      TEXT,
    commune     TEXT,
    phone       TEXT,
    email       CITEXT,
    rc          TEXT,
    nif         TEXT,
    nis         TEXT,
    ai          TEXT,
    rib         TEXT,
    bank_name   TEXT,
    tax_regime  TEXT    NOT NULL DEFAULT 'NORMAL' CHECK (tax_regime IN ('NORMAL', 'IFU')),
    currency    CHAR(3) NOT NULL DEFAULT 'DZD',
    logo_path   TEXT,
    active      BOOLEAN NOT NULL DEFAULT TRUE,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by  BIGINT,
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by  BIGINT
);
CREATE INDEX ON company (tenant_id);

CREATE TABLE depot (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id   BIGINT  NOT NULL REFERENCES tenant(id),
    company_id  BIGINT  NOT NULL REFERENCES company(id),
    code        TEXT    NOT NULL,          -- 'BLI'
    name        TEXT    NOT NULL,          -- 'Dépôt Blida'
    address     TEXT,
    wilaya      TEXT,
    phone       TEXT,
    active      BOOLEAN NOT NULL DEFAULT TRUE,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by  BIGINT,
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by  BIGINT,
    UNIQUE (company_id, code)
);
CREATE INDEX ON depot (tenant_id);

CREATE TABLE app_user (
    id             BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id      BIGINT  NOT NULL REFERENCES tenant(id),
    full_name      TEXT    NOT NULL,
    phone          TEXT    UNIQUE,         -- '+213550123456'
    email          CITEXT  UNIQUE,
    password_hash  TEXT    NOT NULL,       -- never the real password
    language       TEXT    NOT NULL DEFAULT 'fr' CHECK (language IN ('fr', 'ar')),
    is_owner       BOOLEAN NOT NULL DEFAULT FALSE,
    active         BOOLEAN NOT NULL DEFAULT TRUE,
    last_login_at  TIMESTAMPTZ,
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by     BIGINT,
    updated_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by     BIGINT,
    CHECK (phone IS NOT NULL OR email IS NOT NULL)
);
CREATE INDEX ON app_user (tenant_id);

CREATE TABLE role (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id   BIGINT  NOT NULL REFERENCES tenant(id),
    name        TEXT    NOT NULL,
    is_system   BOOLEAN NOT NULL DEFAULT FALSE,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by  BIGINT,
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by  BIGINT,
    UNIQUE (tenant_id, name)
);

CREATE TABLE role_permission (
    tenant_id   BIGINT NOT NULL REFERENCES tenant(id),
    role_id     BIGINT NOT NULL REFERENCES role(id) ON DELETE CASCADE,
    permission  TEXT   NOT NULL,           -- 'invoice.create'
    PRIMARY KEY (role_id, permission)
);

CREATE TABLE user_access (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id   BIGINT NOT NULL REFERENCES tenant(id),
    user_id     BIGINT NOT NULL REFERENCES app_user(id),
    company_id  BIGINT NOT NULL REFERENCES company(id),
    depot_id    BIGINT REFERENCES depot(id),           -- NULL = all depots
    role_id     BIGINT NOT NULL REFERENCES role(id),
    UNIQUE NULLS NOT DISTINCT (user_id, company_id, depot_id)
);
CREATE INDEX ON user_access (tenant_id);

CREATE TABLE document_sequence (
    id           BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id    BIGINT NOT NULL REFERENCES tenant(id),
    company_id   BIGINT NOT NULL REFERENCES company(id),
    depot_id     BIGINT REFERENCES depot(id),          -- NULL = company-wide series
    doc_type     TEXT   NOT NULL,                      -- 'INVOICE', 'DELIVERY'...
    year         INT    NOT NULL,
    prefix       TEXT   NOT NULL,                      -- 'FA-2026-'
    next_number  BIGINT NOT NULL DEFAULT 1,
    padding      INT    NOT NULL DEFAULT 5,            -- 00001
    UNIQUE NULLS NOT DISTINCT (company_id, depot_id, doc_type, year)
);
CREATE INDEX ON document_sequence (tenant_id);

CREATE TABLE audit_log (
    id           BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id    BIGINT      NOT NULL REFERENCES tenant(id),
    user_id      BIGINT      REFERENCES app_user(id),
    at           TIMESTAMPTZ NOT NULL DEFAULT now(),
    entity_type  TEXT        NOT NULL,     -- 'product'
    entity_id    BIGINT      NOT NULL,
    action       TEXT        NOT NULL,     -- 'PRICE_CHANGE'
    old_values   JSONB,
    new_values   JSONB
);
CREATE INDEX ON audit_log (tenant_id, entity_type, entity_id);
CREATE INDEX ON audit_log (tenant_id, at);

-- ============ ROW-LEVEL SECURITY ============
-- current_setting(..., true) returns NULL when the tenant isn't set → no rows visible
DO $$
DECLARE t TEXT;
BEGIN
    FOREACH t IN ARRAY ARRAY['company', 'depot', 'app_user', 'role', 'role_permission',
                             'user_access', 'document_sequence', 'audit_log'] LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY tenant_isolation ON %I
            USING (tenant_id = current_setting(''app.tenant_id'', true)::bigint)
            WITH CHECK (tenant_id = current_setting(''app.tenant_id'', true)::bigint)', t);
    END LOOP;
END $$;

ALTER TABLE tenant ENABLE ROW LEVEL SECURITY;
ALTER TABLE tenant FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON tenant
    USING (id = current_setting('app.tenant_id', true)::bigint);
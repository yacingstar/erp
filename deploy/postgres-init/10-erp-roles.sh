#!/bin/sh
# ============ PRODUCTION DATABASE ROLES (runs ONCE, on the first start of an EMPTY data volume) ============
# The official postgres image runs every *.sh file of /docker-entrypoint-initdb.d/ as its superuser (POSTGRES_USER)
# when it creates a new cluster. This script is the ONLY thing that uses the superuser for the application's setup:
#
#   erp_owner   LOGIN, NOSUPERUSER, CREATEROLE, NOBYPASSRLS. Owns the database "erp" (so it owns the public schema
#               through pg_database_owner). Flyway migrates as erp_owner; the migrations create erp_app (V10) and
#               erp_admin (V12) themselves, and the afterMigrate callback sets erp_app's password (CREATEROLE: a role
#               may manage the roles it created). The onboarding / update-tenant CLIs connect as erp_owner.
#   erp_backup  LOGIN without any password (so it can only connect through the container's local socket, never over
#               the network), NOSUPERUSER, BYPASSRLS + pg_read_all_data: pg_dump sees every tenant's rows (RLS is
#               FORCEd, even the owner would see nothing without a tenant) but can never write anything.
#
# Variables (from deploy/.env through compose.prod.yaml): ERP_DB_OWNER_USER (must be erp_owner),
# ERP_DB_OWNER_PASSWORD (required, no single quote). Never prints a password.
set -eu

: "${ERP_DB_OWNER_PASSWORD:?ERP_DB_OWNER_PASSWORD is required (deploy/.env)}"
OWNER="${ERP_DB_OWNER_USER:-erp_owner}"
if [ "$OWNER" != "erp_owner" ]; then
    echo "10-erp-roles.sh: ERP_DB_OWNER_USER must be erp_owner (got '$OWNER')" >&2
    exit 1
fi
DB="${ERP_DB_NAME:-erp}"

# psql variables (:'owner_password') are quoted by psql itself: the password never goes through the shell into SQL.
psql -v ON_ERROR_STOP=1 --no-psqlrc --username "$POSTGRES_USER" --dbname postgres \
     -v owner_password="$ERP_DB_OWNER_PASSWORD" -v db="$DB" <<'EOSQL'
CREATE ROLE erp_owner LOGIN NOSUPERUSER CREATEROLE NOCREATEDB NOREPLICATION NOBYPASSRLS PASSWORD :'owner_password';
COMMENT ON ROLE erp_owner IS 'Owner of the ERP database: Flyway migrations and the platform CLIs. Not a superuser.';

CREATE ROLE erp_backup LOGIN NOSUPERUSER NOCREATEROLE NOCREATEDB NOREPLICATION BYPASSRLS;
GRANT pg_read_all_data TO erp_backup;
COMMENT ON ROLE erp_backup IS 'pg_dump only (deploy/backup.sh): read-only, sees all rows, no password (local socket only).';

CREATE DATABASE :"db" OWNER erp_owner ENCODING 'UTF8' TEMPLATE template0;
EOSQL

echo "10-erp-roles.sh: roles erp_owner, erp_backup and database $DB created."

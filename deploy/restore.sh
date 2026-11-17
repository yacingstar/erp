#!/usr/bin/env bash
# ============ RESTORE A BACKUP ============
# Usage (in deploy/):
#   ./restore.sh                         CHECK the latest snapshot: restore it into a NEW database
#                                        erp_restore_check, print what it contains, drop it. The real database is
#                                        not touched. (The monthly restore test, DEPLOY.md step 6.)
#   ./restore.sh --snapshot <id>         same with a chosen snapshot (ids: docker compose -f compose.prod.yaml
#                                        run --rm restic snapshots)
#   ./restore.sh --keep                  check, but keep erp_restore_check to look at it with psql
#   ./restore.sh --snapshot <id> --force REPLACE the real database "erp" by the snapshot:
#        1. restore into a new database erp_restore_new and check it (stop here if anything fails);
#        2. stop the backend (nobody can write during the switch);
#        3. rename erp -> erp_before_restore_<date> (KEPT: nothing is deleted) and erp_restore_new -> erp;
#        4. start the backend (Flyway checks the schema, erp_app gets its password again) and wait until healthy.
#      To go back: stop the backend, rename the two databases the other way, start it.
#
# The restore runs as the postgres image's superuser through the container's local socket: loading the rows of
# every tenant into tables with FORCED row-level security needs it (the owner role itself is subject to RLS).
set -Eeuo pipefail

cd "$(dirname "$(readlink -f "$0")")"
# ERP_ENV_FILE / ERP_COMPOSE_OVERRIDE: only for the local test on a PC (DEPLOY.md appendix B).
ENV_FILE="${ERP_ENV_FILE:-.env}"
COMPOSE=(docker compose -f compose.prod.yaml)
if [[ -n "${ERP_COMPOSE_OVERRIDE:-}" ]]; then
    COMPOSE+=(-f "$ERP_COMPOSE_OVERRIDE")
fi
COMPOSE+=(--env-file "$ENV_FILE")
mkdir -p logs restore
LOG=logs/restore.log
SNAPSHOT=latest
FORCE=false
KEEP=false
while [[ $# -gt 0 ]]; do
    case "$1" in
        --snapshot) SNAPSHOT="${2:?--snapshot needs an id}"; shift 2 ;;
        --force) FORCE=true; shift ;;
        --keep) KEEP=true; shift ;;
        *) echo "unknown option: $1 (see the comment at the top of restore.sh)" >&2; exit 2 ;;
    esac
done

log() { echo "$(TZ=Africa/Algiers date '+%Y-%m-%d %H:%M:%S %z') $*" | tee -a "$LOG"; }
trap 'log "RESTORE FAILED (line $LINENO, exit $?)"' ERR
psql_super() { "${COMPOSE[@]}" exec -T postgres psql -v ON_ERROR_STOP=1 -X -q -U postgres "$@"; }

if [[ "$FORCE" == true && "$SNAPSHOT" == latest ]]; then
    echo "--force needs an explicit --snapshot <id> (look at: ${COMPOSE[*]} run --rm restic snapshots)" >&2
    exit 2
fi

log "restore start: snapshot $SNAPSHOT, $([[ $FORCE == true ]] && echo 'REPLACE the real database' || echo 'check only')"

# ---------- 1. get the dump out of restic ----------
rm -rf restore/backups
"${COMPOSE[@]}" run --rm -T restic restore "$SNAPSHOT" --host erp-prod --tag erp-db --target /restore \
    --include /backups/erp.dump 2>&1 | tee -a "$LOG"
DUMP=restore/backups/erp.dump
[[ -s "$DUMP" ]] || { log "RESTORE FAILED: $DUMP missing or empty"; exit 1; }
"${COMPOSE[@]}" exec -T postgres sh -c 'cat > /tmp/erp-restore.dump' < "$DUMP"

# ---------- 2. into a NEW database ----------
TARGET=$([[ "$FORCE" == true ]] && echo erp_restore_new || echo erp_restore_check)
psql_super -d postgres -c "DROP DATABASE IF EXISTS $TARGET WITH (FORCE)"
psql_super -d postgres -c "CREATE DATABASE $TARGET OWNER erp_owner ENCODING 'UTF8' TEMPLATE template0"
"${COMPOSE[@]}" exec -T postgres pg_restore -U postgres -d "$TARGET" --exit-on-error /tmp/erp-restore.dump
"${COMPOSE[@]}" exec -T postgres rm -f /tmp/erp-restore.dump
log "pg_restore into $TARGET OK"

# what the restored database contains (counted as the superuser: RLS does not hide anything from it)
psql_super -d "$TARGET" -c "
SELECT (SELECT max(version::int) FROM flyway_schema_history WHERE success)   AS schema_version,
       (SELECT count(*) FROM tenant)                                          AS tenants,
       (SELECT count(*) FROM app_user)                                        AS users,
       (SELECT count(*) FROM product)                                         AS products,
       (SELECT count(*) FROM customer)                                        AS customers,
       (SELECT count(*) FROM sales_document WHERE status = 'VALIDATED')       AS validated_sales,
       (SELECT max(validated_at) FROM sales_document)                         AS last_validated_sale,
       (SELECT max(at) FROM audit_log)                                        AS last_audit_row" | tee -a "$LOG"

if [[ "$FORCE" != true ]]; then
    if [[ "$KEEP" == true ]]; then
        log "check OK: database $TARGET kept (drop it later: $0 runs DROP itself next time)"
    else
        psql_super -d postgres -c "DROP DATABASE $TARGET WITH (FORCE)"
        log "check OK: snapshot $SNAPSHOT restores and is readable ($TARGET dropped)"
    fi
    exit 0
fi

# ---------- 3. switch (only with --force) ----------
OLD="erp_before_restore_$(TZ=Africa/Algiers date +%Y%m%d_%H%M%S)"
log "stopping the backend"
"${COMPOSE[@]}" stop backend
psql_super -d postgres -c "ALTER DATABASE erp RENAME TO $OLD" -c "ALTER DATABASE erp_restore_new RENAME TO erp"
log "database erp replaced by snapshot $SNAPSHOT; the previous one is kept as $OLD"
"${COMPOSE[@]}" start backend
for _ in $(seq 1 60); do
    STATUS=$(docker inspect --format '{{.State.Health.Status}}' "$("${COMPOSE[@]}" ps -q backend)")
    if [[ "$STATUS" == healthy ]]; then
        log "backend healthy: restore done. Drop the old database when you are sure: "
        log "  ${COMPOSE[*]} exec postgres psql -U postgres -c 'DROP DATABASE $OLD'"
        exit 0
    fi
    sleep 5
done
log "RESTORE: backend NOT healthy after 5 min, look at: ${COMPOSE[*]} logs backend"
exit 1

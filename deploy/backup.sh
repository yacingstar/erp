#!/usr/bin/env bash
# ============ NIGHTLY BACKUP: pg_dump -> restic (encrypted) -> S3-compatible bucket ============
# Usage (in deploy/, as the deploy user):   ./backup.sh [--tag <extra-tag>]
#   --tag pre-deploy    (deploy.sh) marks the snapshot taken just before an update
# Run every night at 02:30 Algiers time by systemd (systemd/erp-backup.timer), see DEPLOY.md step 6.
#
# 1. pg_dump -Fc of the "erp" database, inside the postgres container, as erp_backup (read-only role that sees every
#    tenant's rows: BYPASSRLS + pg_read_all_data, created by postgres-init/10-erp-roles.sh), to backups/erp.dump;
#    checked with pg_restore --list (a dump that can't be read is a failed backup).
# 2. restic backup of that file to RESTIC_REPOSITORY (always the same path, so restic only uploads what changed).
# 3. retention: 7 daily, 4 weekly, 12 monthly snapshots, then prune (deletes the data no snapshot needs any more).
# 4. on Sundays: restic check (the repository's structure is sound).
# Exit code 0 = OK, anything else = FAILED (the log says which step). Log: logs/backup.log (+ the systemd journal).
set -Eeuo pipefail

cd "$(dirname "$(readlink -f "$0")")"
# ERP_ENV_FILE / ERP_COMPOSE_OVERRIDE: only for the local test on a PC (DEPLOY.md appendix B).
ENV_FILE="${ERP_ENV_FILE:-.env}"
COMPOSE=(docker compose -f compose.prod.yaml)
if [[ -n "${ERP_COMPOSE_OVERRIDE:-}" ]]; then
    COMPOSE+=(-f "$ERP_COMPOSE_OVERRIDE")
fi
COMPOSE+=(--env-file "$ENV_FILE")
mkdir -p backups logs restore
LOG=logs/backup.log
EXTRA_TAG=""
if [[ "${1:-}" == "--tag" && -n "${2:-}" ]]; then
    EXTRA_TAG="$2"
fi

log() { echo "$(TZ=Africa/Algiers date '+%Y-%m-%d %H:%M:%S %z') $*" | tee -a "$LOG"; }
trap 'log "BACKUP FAILED (line $LINENO, exit $?)"' ERR

# only one backup at a time (the timer and a manual run, or deploy.sh)
exec 9>backups/.lock
if command -v flock >/dev/null && ! flock -n 9; then
    log "another backup is running: stop"
    exit 1
fi

# the restic settings must be in .env (DEPLOY.md step 6)
set -a
# shellcheck disable=SC1091
. "./$ENV_FILE"
set +a
for var in RESTIC_REPOSITORY RESTIC_PASSWORD; do
    if [[ -z "${!var:-}" ]]; then
        log "BACKUP FAILED: $var is empty in deploy/$ENV_FILE"
        exit 1
    fi
done

START=$(date +%s)
log "backup start${EXTRA_TAG:+ (tag $EXTRA_TAG)}"

# ---------- 1. dump ----------
"${COMPOSE[@]}" exec -T postgres pg_dump -U erp_backup -d erp -Fc --no-password > backups/erp.dump.tmp
"${COMPOSE[@]}" exec -T postgres pg_restore --list < backups/erp.dump.tmp > /dev/null
mv -f backups/erp.dump.tmp backups/erp.dump
SIZE=$(du -h backups/erp.dump | cut -f1)
log "dump OK: backups/erp.dump ($SIZE)"

# ---------- 2. restic backup ----------
TAGS=(--tag erp-db)
if [[ -n "$EXTRA_TAG" ]]; then
    TAGS+=(--tag "$EXTRA_TAG")
fi
"${COMPOSE[@]}" run --rm -T restic backup /backups/erp.dump --host erp-prod "${TAGS[@]}" 2>&1 | tee -a "$LOG"

# ---------- 3. retention + prune ----------
"${COMPOSE[@]}" run --rm -T restic forget --host erp-prod --tag erp-db --group-by host,tags \
    --keep-daily 7 --keep-weekly 4 --keep-monthly 12 --prune 2>&1 | tee -a "$LOG"

# ---------- 4. weekly check ----------
if [[ "$(TZ=Africa/Algiers date +%u)" == "7" ]]; then
    "${COMPOSE[@]}" run --rm -T restic check 2>&1 | tee -a "$LOG"
fi

log "backup OK in $(( $(date +%s) - START )) s"

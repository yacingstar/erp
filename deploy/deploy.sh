#!/usr/bin/env bash
# ============ UPDATE THE ERP (or roll back) ============
# Usage (in deploy/, as the deploy user):
#   ./deploy.sh                      update to the latest commit of the current branch:
#                                    1. git pull (fast-forward only)   2. backup tagged "pre-deploy" (stop if it fails)
#                                    3. build the images, tagged with the commit (erp-backend:<commit>, erp-web:<commit>)
#                                    4. docker compose up -d (Flyway migrates the database when the backend starts)
#                                    5. wait until the backend is healthy, check https://<domain>/api/health, show status
#   ./deploy.sh --rollback <commit>  start the images of an EARLIER deploy again (no pull, no build). If the newer version
#                                    ran a migration the old code can't work with, ALSO restore the "pre-deploy" backup:
#                                    ./restore.sh --snapshot <id> --force   (DEPLOY.md step 8)
#   ./deploy.sh --skip-backup        (only if the backup itself is broken and you know why)
# Every deploy is written to logs/deploy.log (date, previous tag -> new tag).
set -Eeuo pipefail

cd "$(dirname "$(readlink -f "$0")")"
# ERP_ENV_FILE / ERP_COMPOSE_OVERRIDE: only for the local test on a PC (DEPLOY.md appendix B).
ENV_FILE="${ERP_ENV_FILE:-.env}"
COMPOSE=(docker compose -f compose.prod.yaml)
if [[ -n "${ERP_COMPOSE_OVERRIDE:-}" ]]; then
    COMPOSE+=(-f "$ERP_COMPOSE_OVERRIDE")
fi
COMPOSE+=(--env-file "$ENV_FILE")
mkdir -p logs
LOG=logs/deploy.log
ROLLBACK=""
SKIP_BACKUP=false
while [[ $# -gt 0 ]]; do
    case "$1" in
        --rollback) ROLLBACK="${2:?--rollback needs a commit / image tag}"; shift 2 ;;
        --skip-backup) SKIP_BACKUP=true; shift ;;
        *) echo "unknown option: $1 (see the comment at the top of deploy.sh)" >&2; exit 2 ;;
    esac
done

log() { echo "$(TZ=Africa/Algiers date '+%Y-%m-%d %H:%M:%S %z') $*" | tee -a "$LOG"; }
trap 'log "DEPLOY FAILED (line $LINENO, exit $?)"' ERR

[[ -f "$ENV_FILE" ]] || { echo "deploy/.env is missing (cp .env.example .env, then fill it: DEPLOY.md step 4)" >&2; exit 1; }
DOMAIN=$(grep -E '^ERP_DOMAIN=' "$ENV_FILE" | cut -d= -f2-)
PREVIOUS=$(docker inspect --format '{{.Config.Image}}' "$("${COMPOSE[@]}" ps -q backend 2>/dev/null)" 2>/dev/null \
    | sed 's/.*://' || true)

if [[ -n "$ROLLBACK" ]]; then
    TAG="$ROLLBACK"
    docker image inspect "erp-backend:$TAG" "erp-web:$TAG" > /dev/null \
        || { log "no images erp-backend:$TAG / erp-web:$TAG on this server (docker images | grep erp-)"; exit 1; }
    log "ROLLBACK ${PREVIOUS:-none} -> $TAG"
else
    git -C .. pull --ff-only
    TAG=$(git -C .. rev-parse --short=12 HEAD)
    log "deploy ${PREVIOUS:-none} -> $TAG ($(git -C .. log -1 --format=%s))"
    if [[ "$SKIP_BACKUP" == true ]]; then
        log "pre-deploy backup SKIPPED (--skip-backup)"
    elif [[ -n "$("${COMPOSE[@]}" ps -q postgres 2>/dev/null)" ]]; then
        ./backup.sh --tag pre-deploy
    else
        log "no running database yet (first start): no pre-deploy backup"
    fi
    ERP_IMAGE_TAG="$TAG" "${COMPOSE[@]}" build --pull=false backend caddy
fi

ERP_IMAGE_TAG="$TAG" "${COMPOSE[@]}" up -d --remove-orphans

log "waiting for the backend (Flyway migrations run now)..."
for i in $(seq 1 60); do
    STATUS=$(docker inspect --format '{{.State.Health.Status}}' "$("${COMPOSE[@]}" ps -q backend)" 2>/dev/null || echo starting)
    [[ "$STATUS" == healthy ]] && break
    if [[ "$i" == 60 ]]; then
        log "backend NOT healthy after 5 min (status $STATUS): ${COMPOSE[*]} logs --tail 200 backend"
        exit 1
    fi
    sleep 5
done
log "backend healthy"

if curl -fsS --max-time 10 ${ERP_CURL_INSECURE:+-k} "https://$DOMAIN/api/health" > /dev/null; then
    log "https://$DOMAIN/api/health OK"
else
    log "WARNING: https://$DOMAIN/api/health does not answer from this server (DNS? certificate?): check it in a browser"
fi
"${COMPOSE[@]}" ps
# keep the ERP_IMAGE_TAG of this deploy for the next "docker compose" commands typed by hand
if grep -qE '^ERP_IMAGE_TAG=' "$ENV_FILE"; then
    sed -i "s/^ERP_IMAGE_TAG=.*/ERP_IMAGE_TAG=$TAG/" "$ENV_FILE"
else
    echo "ERP_IMAGE_TAG=$TAG" >> "$ENV_FILE"
fi
log "deploy OK: $TAG (previous: ${PREVIOUS:-none}; to go back: ./deploy.sh --rollback ${PREVIOUS:-<tag>})"

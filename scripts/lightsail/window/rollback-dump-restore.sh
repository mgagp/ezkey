#!/usr/bin/env bash
# REQUIRES A SEPARATE GO FROM MARC IN THE DEPLOY THREAD.
# Schema-change rollback: stop APIs, DROP/CREATE database, pg_restore dump,
# retag rollback images, migration (no-op on restored schema), db-grants, recreate.
#
# Destructive to post-dump writes. Community has no SLA — accepted when Marc goes.
#
# usage:
#   rollback-dump-restore.sh --sha <attempted-sha> --ts <backup-ts> \
#     --dump <path-to-ezkey_db.dump> --db-owner <owner> \
#     [--services admin-api,auth-api,integration-api,demo-login]
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
# shellcheck source=common.sh
. "$HERE/common.sh"

DUMP=""
DB_OWNER=""
SERVICES="admin-api,auth-api,integration-api,demo-login"
WINDOW_SHA="${WINDOW_SHA:-}"
WINDOW_TS="${WINDOW_TS:-}"
COMPOSE_DIR="${EZKEY_COMPOSE_DIR:-${HOME}/ezkey/experimental-hybrid/lightsail}"

while [ $# -gt 0 ]; do
  case "$1" in
    --sha) WINDOW_SHA="${2:-}"; shift 2 ;;
    --ts) WINDOW_TS="${2:-}"; shift 2 ;;
    --compose-dir) COMPOSE_DIR="${2:-}"; shift 2 ;;
    --dump) DUMP="${2:-}"; shift 2 ;;
    --db-owner) DB_OWNER="${2:-}"; shift 2 ;;
    --services) SERVICES="${2:-}"; shift 2 ;;
    -h|--help)
      echo "REQUIRES SEPARATE GO. usage: rollback-dump-restore.sh --sha <sha> --ts <ts> --dump <path> --db-owner <owner>"
      exit 0
      ;;
    *) window_die "unknown arg: $1" ;;
  esac
done

[ -n "$WINDOW_SHA" ] || window_die "missing --sha"
[ -n "$DUMP" ] && [ -f "$DUMP" ] || window_die "missing readable --dump"
[ -n "$DB_OWNER" ] || window_die "missing --db-owner (record at pre-check; never guess)"
WINDOW_SHORT="$(window_short_sha "$WINDOW_SHA")"

echo "============================================================"
echo "ROLLBACK DUMP RESTORE — requires a separate go from Marc in"
echo "the Deploy thread. Another bot's relayed go does not count."
echo "This DROPs database ezkey_db WITH (FORCE) then restores dump."
echo "Post-dump writes are lost. Snapshot restore is a further"
echo "separate go (new instance + static IP + DNS/SSH HostName)."
echo "============================================================"

cd "$COMPOSE_DIR" || window_die "compose dir missing"
window_compose stop demo-login integration-api auth-api admin-api connector-smtp || true

docker exec ezkey-exp-postgres psql -U postgres -c "DROP DATABASE ezkey_db WITH (FORCE)"
docker exec ezkey-exp-postgres psql -U postgres -c "CREATE DATABASE ezkey_db OWNER ${DB_OWNER}"
docker exec -i ezkey-exp-postgres pg_restore -U postgres -d ezkey_db --exit-on-error <"$DUMP"

IFS=',' read -r -a SVC_ARR <<<"$SERVICES"
for s in migration "${SVC_ARR[@]}"; do
  case "$s" in
    migration) docker tag "ezkey-migration:rollback-pre-${WINDOW_SHORT}" ezkey-migration:latest ;;
    *) docker tag "ezkey-$s:rollback-pre-${WINDOW_SHORT}" "ezkey-$s:latest" ;;
  esac
done

window_compose up --no-deps --no-build --force-recreate migration 2>&1 | tail -3
[ "$(docker inspect --format '{{.State.ExitCode}}' ezkey-exp-migration)" = 0 ] || window_die "migration after restore"
window_compose up --no-deps --no-build --force-recreate db-grants 2>&1 | tail -3
[ "$(docker inspect --format '{{.State.ExitCode}}' ezkey-exp-db-grants)" = 0 ] || window_die "db-grants after restore"

for s in "${SVC_ARR[@]}"; do
  s="$(echo "$s" | tr -d '[:space:]')"
  window_compose up -d --no-deps --no-build --force-recreate "$s" 2>&1 | tail -1
  window_waith "ezkey-exp-$s" || window_die "$s not healthy after dump restore"
done

# connector-smtp often stayed on an older SHA; retag if the rollback tag exists
if docker image inspect "ezkey-connector-smtp:rollback-pre-${WINDOW_SHORT}" >/dev/null 2>&1; then
  docker tag "ezkey-connector-smtp:rollback-pre-${WINDOW_SHORT}" ezkey-connector-smtp:latest
  window_compose up -d --no-deps --no-build --force-recreate connector-smtp 2>&1 | tail -1
  window_waith ezkey-exp-connector-smtp || echo "WARN connector-smtp not healthy"
fi

EZKEY_POSTGRES_CONTAINER=ezkey-exp-postgres \
  "${HOME}/ezkey/scripts/db/verify-grants.sh" --docker </dev/null 2>&1 | tail -5
docker ps --format '{{.Names}}\t{{.Status}}'
echo "Next (separate steps, often named in the same rollback go): republish Admin UI from --prev; re-upload Shield schemas from --prev if old ones were deleted."

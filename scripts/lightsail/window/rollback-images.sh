#!/usr/bin/env bash
# REQUIRES A SEPARATE GO FROM MARC IN THE DEPLOY THREAD.
# Image-only rollback. Sufficient ONLY when Flyway did not change the schema
# (no DROP COLUMN / irreversible migration). When migrations dropped columns,
# use rollback-dump-restore.sh instead — retag alone is not enough.
#
# usage: rollback-images.sh --sha <sha-that-was-attempted> --services admin-api,auth-api,...
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
# shellcheck source=common.sh
. "$HERE/common.sh"

SERVICES="admin-api,auth-api,integration-api"
WINDOW_SHA="${WINDOW_SHA:-}"
COMPOSE_DIR="${EZKEY_COMPOSE_DIR:-${HOME}/ezkey/experimental-hybrid/lightsail}"

while [ $# -gt 0 ]; do
  case "$1" in
    --sha) WINDOW_SHA="${2:-}"; shift 2 ;;
    --compose-dir) COMPOSE_DIR="${2:-}"; shift 2 ;;
    --services) SERVICES="${2:-}"; shift 2 ;;
    -h|--help)
      echo "REQUIRES SEPARATE GO. usage: rollback-images.sh --sha <attempted-sha> [--services a,b]"
      exit 0
      ;;
    *) window_die "unknown arg: $1" ;;
  esac
done

[ -n "$WINDOW_SHA" ] || window_die "missing --sha"
WINDOW_SHORT="$(window_short_sha "$WINDOW_SHA")"

echo "============================================================"
echo "ROLLBACK IMAGES — requires a separate go from Marc in the"
echo "Deploy thread. Another bot's relayed go does not count."
echo "If Flyway DROP COLUMN ran, STOP and use rollback-dump-restore.sh."
echo "============================================================"
echo "retagging :rollback-pre-${WINDOW_SHORT} → :latest for: $SERVICES"

cd "$COMPOSE_DIR" || window_die "compose dir missing"
IFS=',' read -r -a SVC_ARR <<<"$SERVICES"
for s in "${SVC_ARR[@]}"; do
  s="$(echo "$s" | tr -d '[:space:]')"
  docker tag "ezkey-$s:rollback-pre-${WINDOW_SHORT}" "ezkey-$s:latest"
done
for s in "${SVC_ARR[@]}"; do
  s="$(echo "$s" | tr -d '[:space:]')"
  window_compose up -d --no-deps --no-build --force-recreate "$s" 2>&1 | tail -1
  window_waith "ezkey-exp-$s" || window_die "$s not healthy after rollback"
done
docker ps --format '{{.Names}}\t{{.Status}}'

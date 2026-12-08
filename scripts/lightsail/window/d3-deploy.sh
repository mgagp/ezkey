#!/usr/bin/env bash
# Host deploy step: optional stop → migration → db-grants → recreate services one at a time.
#
# usage:
#   d3-deploy.sh --sha <sha> [options]
#
# Options (after common flags):
#   --stop-apis-first     Stop demo-login + 3 APIs before migration (required when DROP COLUMN)
#   --with-migration      Recreate migration one-shot; expect exit 0
#   --with-db-grants      Recreate db-grants after migration (compose depends_on migration)
#   --services <list>     Comma-separated compose services to recreate
#                         (default: admin-api,auth-api,integration-api)
#   --also-caddy          Recreate caddy after APIs
#   --also-collector      Recreate javamelody-collector after APIs
#
# Order note: Lightsail compose makes db-grants depend on migration
# (service_completed_successfully). Always run migration before db-grants when both run.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
# shellcheck source=common.sh
. "$HERE/common.sh"

STOP_FIRST=0
WITH_MIGRATION=0
WITH_GRANTS=0
ALSO_CADDY=0
ALSO_COLLECTOR=0
SERVICES="admin-api,auth-api,integration-api"

# Parse common + local flags
WINDOW_SHA="${WINDOW_SHA:-}"
WINDOW_PREV="${WINDOW_PREV:-}"
WINDOW_TS="${WINDOW_TS:-}"
COMPOSE_DIR="${EZKEY_COMPOSE_DIR:-${HOME}/ezkey/experimental-hybrid/lightsail}"
SSH_HOST="${LIGHTSAIL_SSH_HOST:-ezkey-online}"
BACKUP_LOCAL="${EZKEY_WINDOW_BACKUP_DIR:-}"
WINDOW_DIR="${EZKEY_WINDOW_DIR:-}"

while [ $# -gt 0 ]; do
  case "$1" in
    --sha) WINDOW_SHA="${2:-}"; shift 2 ;;
    --prev) WINDOW_PREV="${2:-}"; shift 2 ;;
    --ts) WINDOW_TS="${2:-}"; shift 2 ;;
    --compose-dir) COMPOSE_DIR="${2:-}"; shift 2 ;;
    --ssh-host) SSH_HOST="${2:-}"; shift 2 ;;
    --backup-local) BACKUP_LOCAL="${2:-}"; shift 2 ;;
    --window-dir) WINDOW_DIR="${2:-}"; shift 2 ;;
    --stop-apis-first) STOP_FIRST=1; shift ;;
    --with-migration) WITH_MIGRATION=1; shift ;;
    --with-db-grants) WITH_GRANTS=1; shift ;;
    --services) SERVICES="${2:-}"; shift 2 ;;
    --also-caddy) ALSO_CADDY=1; shift ;;
    --also-collector) ALSO_COLLECTOR=1; shift ;;
    -h|--help)
      window_usage_common
      echo "  --stop-apis-first --with-migration --with-db-grants --services a,b --also-caddy --also-collector"
      exit 0
      ;;
    *) window_die "unknown arg: $1" ;;
  esac
done

[ -n "$WINDOW_SHA" ] || window_die "missing --sha"
WINDOW_SHORT="$(window_short_sha "$WINDOW_SHA")"
export WINDOW_SHA WINDOW_SHORT

cd "$COMPOSE_DIR" || window_die "compose dir missing: $COMPOSE_DIR"
C() { window_compose "$@"; }

die() { window_die "$*"; }
P() { window_psql "$1"; }

C config -q || die "compose config"
echo "start $(date -u +%FT%TZ); flyway: $(P "select max(installed_rank)||'/'||max(version::int) from flyway_schema_history where success")"

if [ "$STOP_FIRST" = 1 ]; then
  echo "stop consumers before schema-changing migration"
  C stop demo-login integration-api auth-api admin-api
fi

if [ "$WITH_MIGRATION" = 1 ]; then
  echo "migration recreate $(date -u +%T)"
  C up --no-deps --no-build --force-recreate migration 2>&1 | tail -3
  [ "$(docker inspect --format '{{.State.ExitCode}}' ezkey-exp-migration)" = 0 ] || die "migration exit non-zero"
  docker logs ezkey-exp-migration 2>&1 | grep -E 'Successfully applied|ERROR' | cut -c1-200 | tail -8 || true
  P "select version, success from flyway_schema_history order by installed_rank desc limit 5"
fi

if [ "$WITH_GRANTS" = 1 ]; then
  echo "db-grants recreate $(date -u +%T) (after migration when both run)"
  C up --no-deps --no-build --force-recreate db-grants 2>&1 | tail -3
  [ "$(docker inspect --format '{{.State.ExitCode}}' ezkey-exp-db-grants)" = 0 ] || die "db-grants exit non-zero"
  # grep -c exits 1 when there are zero matches; under pipefail that aborts the deploy.
  grants_lines=$(docker logs ezkey-exp-db-grants 2>&1 | grep -c 'Grants applied' || true)
  echo "Grants applied lines: ${grants_lines}"
fi

IFS=',' read -r -a SVC_ARR <<<"$SERVICES"
for s in "${SVC_ARR[@]}"; do
  s="$(echo "$s" | tr -d '[:space:]')"
  [ -n "$s" ] || continue
  img="ezkey-$s"
  case "$s" in
    javamelody-collector) img="ezkey-javamelody-collector" ;;
    caddy) img="caddy" ;;
  esac
  if [ "$img" != caddy ] && [ "$img" != ezkey-javamelody-collector ]; then
    [ "$(docker inspect --format '{{ index .Config.Labels "org.opencontainers.image.revision" }}' "$img:latest" 2>/dev/null || true)" = "$WINDOW_SHA" ] \
      || die "$img:latest label != SHA (image not loaded?)"
  fi
  c="ezkey-exp-$s"
  echo "recreate $s $(date -u +%T)"
  C up -d --no-deps --no-build --force-recreate "$s" 2>&1 | tail -1
  window_waith "$c" || {
    docker logs --tail 40 "$c" 2>&1 | grep -E 'ERROR|Caused|refus|APPLICATION FAILED' | cut -c1-240 | head -8 || true
    die "$s not healthy"
  }
  case "$s" in
    *-api)
      docker logs "$c" 2>&1 | grep -E 'Keyset loaded|Materializing|Generating new keyset' | cut -c1-200 | tail -2 || true
      docker logs "$c" 2>&1 | grep -qE 'Materializing|Generating new keyset' && die "new keyset on $s"
      printf '  label=%s\n' "$(docker inspect --format '{{ index .Config.Labels "org.opencontainers.image.revision" }}' "$c")"
      ;;
  esac
done

if [ "$ALSO_CADDY" = 1 ]; then
  echo "recreate caddy $(date -u +%T)"
  C up -d --no-deps --no-build --force-recreate caddy 2>&1 | tail -1
  sleep 5
fi
if [ "$ALSO_COLLECTOR" = 1 ]; then
  echo "recreate javamelody-collector $(date -u +%T)"
  C up -d --no-deps --no-build --force-recreate javamelody-collector 2>&1 | tail -1
  window_waith ezkey-exp-javamelody-collector || echo "WARN collector not healthy (not a guard)"
fi

echo "flyway after: $(P "select max(installed_rank)||'/'||max(version::int) from flyway_schema_history where success")"
docker ps --format '{{.Names}}\t{{.Status}}\t{{.Image}}'
EZKEY_POSTGRES_CONTAINER=ezkey-exp-postgres \
  "${HOME}/ezkey/scripts/db/verify-grants.sh" --docker </dev/null 2>&1 | tail -5
echo "end $(date -u +%FT%TZ)"

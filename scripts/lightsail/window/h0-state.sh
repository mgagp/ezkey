#!/usr/bin/env bash
# Host read-only state dump before / after a window. Counts and names only.
# Covers playbook §4.1: Flyway, DB owner, CHALLENGE key names, keyset metadata.
# usage: h0-state.sh --sha <sha> [--compose-dir <path>]
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
# shellcheck source=common.sh
. "$HERE/common.sh"
window_parse_args "$@" || { window_usage_common; exit 0; }

cd "$COMPOSE_DIR" || window_die "compose dir missing: $COMPOSE_DIR"
date -u +%FT%TZ
docker ps --format '{{.Names}}\t{{.Status}}\t{{.Image}}'
for i in ezkey-migration ezkey-admin-api ezkey-auth-api ezkey-integration-api ezkey-demo-login ezkey-connector-smtp; do
  printf '%s ' "$i"
  docker inspect --format '{{ index .Config.Labels "org.opencontainers.image.revision" }} {{.Id}}' "$i:latest" 2>&1 | cut -c1-60
done
docker images --format '{{.Repository}}:{{.Tag}}' | grep -E 'rollback|javamelody|caddy' || true
docker inspect --format '{{.Image}} {{.Config.Image}}' ezkey-exp-caddy
echo "--- env keys (names only)"
grep -E '^(EZKEY_DB_CRYPTO_PASSWORD|EZKEY_ADMIN_LOGIN_DECOY_KEY|EZKEY_RUNTIME_REQUIRE_RATE_LIMITS|EZKEY_TRUSTED_PROXIES_CIDRS|EZKEY_TRUSTED_PROXIES_REQUIRED)=' .env | cut -d= -f1 || true
echo "--- rate-limit keys set to false (names only)"
grep -iE '^[A-Z_]*RATE_LIMIT[A-Z_]*ENABLED=(false|0|no)' .env | cut -d= -f1 || true
echo "--- CHALLENGE key names only (any *CHALLENGE_DIGITS*=1 → STOP; admin-api @Min(2))"
challenge_names=$(grep -oE '^[A-Z0-9_]*CHALLENGE[A-Z0-9_]*' .env || true)
if [ -z "$challenge_names" ]; then
  echo "none"
else
  printf '%s\n' "$challenge_names"
  if grep -E '^[A-Z0-9_]*CHALLENGE_DIGITS[A-Z0-9_]*=1$' .env >/dev/null 2>&1; then
    window_die "CHALLENGE_DIGITS=1 is set — admin-api requires @Min(2)"
  fi
fi
echo "--- env lines / mode"
wc -l < .env
stat -c '%a %U' .env
echo "--- deployed files sha"
sha256sum docker-compose.yml docker-compose.javamelody.yml docker-compose.connector-smtp.yml Caddyfile.ezkey-online
ls -la ~/ezkey-backups/ 2>/dev/null | tail -5 || true
df -h / | tail -1
echo "--- flyway"
window_psql "select max(installed_rank), max(version::int) from flyway_schema_history where success"
echo "--- db owner (for dump restore --db-owner)"
window_psql "select datname||'|'||pg_get_userbyid(datdba) from pg_database where datname = current_database()"
echo "--- keyset metadata (version / length / last_updated only; never key material)"
window_psql "select version||'|'||length(keyset_data)||'|'||last_updated_at from ezkey_keyset_blob"
echo "target short sha expected on images after deploy: $WINDOW_SHORT"

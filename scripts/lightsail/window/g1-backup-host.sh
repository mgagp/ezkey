#!/usr/bin/env bash
# Guard 1 on the host: pg_dump, conf/certs copy, key archive, rollback image tags.
# usage: g1-backup-host.sh --sha <sha> --ts <YYYYMMDD-HHMM> [--compose-dir <path>]
# Does NOT create the Lightsail snapshot (see g1-snapshot.sh) and does NOT copy off-VM.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
# shellcheck source=common.sh
. "$HERE/common.sh"
window_parse_args "$@" || { window_usage_common; exit 0; }
window_require_ts

cd "$COMPOSE_DIR" || window_die "compose dir missing: $COMPOSE_DIR"
B=~/ezkey-backups/pre-${WINDOW_SHORT}-${WINDOW_TS}
K=~/ezkey-backups/keys-pre-${WINDOW_SHORT}-${WINDOW_TS}
(umask 077; mkdir -p "$B/db" "$B/conf" "$B/certs" "$K")
docker exec ezkey-exp-postgres pg_dump -U postgres -Fc ezkey_db >"$B/db/ezkey_db.dump" </dev/null
chmod 600 "$B/db/ezkey_db.dump"
echo "dump bytes: $(stat -c %s "$B/db/ezkey_db.dump")"
docker exec -i ezkey-exp-postgres pg_restore --list <"$B/db/ezkey_db.dump" | grep -c . | sed 's/^/pg_restore --list lines: /'
window_psql "select 'flyway max rank/version: '||max(installed_rank)||'/'||max(version::int) from flyway_schema_history where success"
cp -p .env docker-compose.yml docker-compose.javamelody.yml docker-compose.connector-smtp.yml Caddyfile.ezkey-online "$B/conf/"
[ -f connector-smtp.env ] && cp -p connector-smtp.env "$B/conf/" || true
cp -p caddy-certs/origin.pem caddy-certs/origin-key.pem "$B/certs/"
( cd "$B" && sha256sum db/* conf/* conf/.env certs/* >SHA256SUMS && sha256sum db/* >SHA256SUMS.db )
echo "conf files: $(ls -A "$B/conf" | wc -l), certs: $(ls "$B/certs" | wc -l)"
VOL=$(docker inspect ezkey-exp-admin-api --format '{{range .Mounts}}{{if eq .Destination "/etc/ezkey"}}{{.Name}}{{end}}{{end}}')
[ -n "$VOL" ] || window_die "encryption-secrets volume not resolved"
echo "keys volume resolved: yes"
docker run --rm --pull never -v "$VOL":/s:ro -v "$K":/b alpine:latest \
  sh -c 'umask 077; tar -C /s -cf /b/encryption-secrets.tar . && chown '"$(id -u):$(id -g)"' /b/encryption-secrets.tar && tar -tf /b/encryption-secrets.tar | grep -vc /$' \
  | sed 's/^/key archive entries (files): /'
( cd "$K" && sha256sum encryption-secrets.tar >SHA256SUMS )
for i in ezkey-migration ezkey-admin-api ezkey-auth-api ezkey-integration-api ezkey-demo-login ezkey-connector-smtp; do
  docker tag "$i:latest" "$i:rollback-pre-${WINDOW_SHORT}"
done
docker tag ezkey-javamelody-collector:2.9.0 "ezkey-javamelody-collector:rollback-pre-${WINDOW_SHORT}" 2>/dev/null || true
docker tag caddy:2-alpine "caddy:rollback-pre-${WINDOW_SHORT}" 2>/dev/null || true
for i in ezkey-migration ezkey-admin-api ezkey-auth-api ezkey-integration-api ezkey-demo-login ezkey-connector-smtp; do
  printf '%s rollback-tag=rollback-pre-%s\n' "$i" "$WINDOW_SHORT"
done
echo "B=$B K=$K"

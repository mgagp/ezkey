#!/usr/bin/env bash
# Guard 3 evidence helper on the host: audit counts since WINDOW_START (no IPs / usernames).
# Human MFA on Admin UI + Demo Login / Pixel remains the actual Guard 3.
# usage: g3-smoke-evidence.sh <WINDOW_START iso UTC>
set -euo pipefail
WS="${1:-}"
[ -n "$WS" ] || { echo "usage: g3-smoke-evidence.sh <WINDOW_START iso UTC>" >&2; exit 2; }
P() { docker exec ezkey-exp-postgres psql -U postgres -d ezkey_db -Atc "$1" </dev/null; }
echo "audit since $WS (event_type|event_status|api|count):"
P "select event_type, event_status, api_name, count(*) from ezkey_audit_log where created_at >= timestamptz '$WS' group by 1,2,3 order by 1,2,3" | sed 's/^/  /'
echo "distinct client ip in audit since start: $(P "select count(distinct ip_address) from ezkey_audit_log where created_at >= timestamptz '$WS' and ip_address is not null")"
for c in ezkey-exp-admin-api ezkey-exp-auth-api ezkey-exp-demo-login; do
  echo "$c ERROR since start: $(docker logs --since "$WS" "$c" 2>&1 | grep -c ' ERROR ' || true)"
done

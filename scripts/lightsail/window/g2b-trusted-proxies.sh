#!/usr/bin/env bash
# Guard 2 — trusted proxies, scoped to admin-api.
#
# Caddy on ezkey.online only writes an access log for admin-api
# /api/v1/admin/auth/* (log_skip on every other path; auth-api, integration-api
# and demo-login have no access log). Compare that Caddy client_ip set with the
# audit IP set for api_name='ADMIN_API'. INTEGRATION_API AUTH_ATTEMPT_CREATED
# rows from an internal creator are excluded.
#
# Generate the two client IPs with two Admin UI browser logins, each from a
# different egress network. Auth-api / mobile dual-network traffic is
# informational only and does not satisfy this guard.
#
# usage: g2b-trusted-proxies.sh <WINDOW_START iso UTC> <epoch>
# counts and classes only — never print IPs, usernames, or hostnames
set -euo pipefail
WS="${1:-}"
EP="${2:-}"
[ -n "$WS" ] && [ -n "$EP" ] || {
  echo "usage: g2b-trusted-proxies.sh <WINDOW_START iso UTC> <epoch>" >&2
  exit 2
}

P() { docker exec ezkey-exp-postgres psql -U postgres -d ezkey_db -Atc "$1" </dev/null; }
priv='^(10\.|172\.(1[6-9]|2[0-9]|3[01])\.|192\.168\.)'
cf='^(104\.(1[6-9]|2[0-3])\.|172\.(6[4-9]|7[01])\.|162\.15[89]\.|141\.101\.|108\.162\.|188\.114\.|173\.245\.|2606:4700:|2400:cb00:)'

docker logs ezkey-exp-caddy 2>&1 | jq -r --argjson t "$EP" '
  select(.ts >= $t and .request != null
         and (.request.host // "") == "admin-api.ezkey.online"
         and ((.request.uri // .request.url // "") | startswith("/api/v1/admin/auth/")))
  | .request.client_ip // empty
' | awk 'NF' | sort -u > /tmp/g2b-c.txt

echo "g2b scope: Caddy admin-api /api/v1/admin/auth/* vs audit api_name=ADMIN_API"
echo "caddy admin-auth distinct client_ip: $(wc -l < /tmp/g2b-c.txt)"
echo "caddy admin-auth status counts:"
docker logs ezkey-exp-caddy 2>&1 | jq -r --argjson t "$EP" '
  select(.ts >= $t and .request != null
         and (.request.host // "") == "admin-api.ezkey.online"
         and ((.request.uri // .request.url // "") | startswith("/api/v1/admin/auth/")))
  | ((.status // 0)|tostring)
' | sort | uniq -c | sed 's/^/  /'

awk -v p="$priv" -v c="$cf" '
  $0 ~ p {pr++; next}
  $0 ~ c {cf++; next}
  /:/ {v6++; next}
  {pub++}
  END{printf "caddy admin-auth IP class (distinct): private/docker=%d cf-edge=%d other-v6=%d other-public-v4=%d\n", pr+0,cf+0,v6+0,pub+0}
' /tmp/g2b-c.txt

P "select ip_address from ezkey_audit_log
     where created_at >= timestamptz '$WS'
       and api_name = 'ADMIN_API'
       and ip_address is not null" | sort -u > /tmp/g2b-a.txt

echo "audit ADMIN_API rows since start: $(P "select count(*) from ezkey_audit_log where created_at >= timestamptz '$WS' and api_name='ADMIN_API'") ; distinct ip: $(wc -l < /tmp/g2b-a.txt)"
echo "audit ADMIN_API by event_type|event_status|count:"
# One select-list expression only — ORDER BY 1,2 failed under Postgres
# ("ORDER BY position 2 is not in select list") and aborted before the verdict.
P "select event_type||'|'||event_status||'|'||count(*) from ezkey_audit_log
     where created_at >= timestamptz '$WS' and api_name='ADMIN_API'
     group by event_type, event_status
     order by event_type, event_status" | sed 's/^/  /'

awk -v p="$priv" -v c="$cf" '
  $0 ~ p {pr++; next}
  $0 ~ c {cf++; next}
  /:/ {v6++; next}
  {pub++}
  END{printf "audit ADMIN_API IP class (distinct): private/docker=%d cf-edge=%d other-v6=%d other-public-v4=%d\n", pr+0,cf+0,v6+0,pub+0}
' /tmp/g2b-a.txt

echo "admin-api sets equal: $(cmp -s /tmp/g2b-c.txt /tmp/g2b-a.txt && echo yes || echo no)"
echo "intersection=$(comm -12 /tmp/g2b-c.txt /tmp/g2b-a.txt | wc -l) only-caddy=$(comm -23 /tmp/g2b-c.txt /tmp/g2b-a.txt | wc -l) only-audit=$(comm -13 /tmp/g2b-c.txt /tmp/g2b-a.txt | wc -l)"

cc=$(wc -l < /tmp/g2b-c.txt)
ac=$(wc -l < /tmp/g2b-a.txt)
cpriv=$(grep -cE "$priv" /tmp/g2b-c.txt || true)
apriv=$(grep -cE "$priv" /tmp/g2b-a.txt || true)
ccf=$(grep -cE "$cf" /tmp/g2b-c.txt || true)
acf=$(grep -cE "$cf" /tmp/g2b-a.txt || true)
eq=0
cmp -s /tmp/g2b-c.txt /tmp/g2b-a.txt && eq=1
bad=$((cpriv + apriv + ccf + acf))
if [ "$cc" -ge 2 ] && [ "$ac" -ge 2 ] && [ "$eq" = 1 ] && [ "$bad" = 0 ]; then
  echo "G2b verdict: GO"
else
  echo "G2b verdict: NO-GO (caddy_distinct=$cc audit_distinct=$ac sets_equal=$eq private_or_cf=$bad)"
fi

P "select ip_address from ezkey_audit_log
     where created_at >= timestamptz '$WS'
       and api_name = 'AUTH_API'
       and ip_address is not null" | sort -u > /tmp/g2b-au.txt
echo "informational auth-api audit distinct IPs: $(wc -l < /tmp/g2b-au.txt)"
awk -v p="$priv" -v c="$cf" '
  $0 ~ p {pr++; next}
  $0 ~ c {cf++; next}
  /:/ {v6++; next}
  {pub++}
  END{printf "informational auth-api IP class (distinct): private/docker=%d cf-edge=%d other-v6=%d other-public-v4=%d\n", pr+0,cf+0,v6+0,pub+0}
' /tmp/g2b-au.txt

rm -f /tmp/g2b-c.txt /tmp/g2b-a.txt /tmp/g2b-au.txt

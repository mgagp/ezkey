#!/usr/bin/env bash
# Host log hygiene counts (#737, ERROR/WARN, audit HMAC init). Not a guard.
set -euo pipefail
for c in ezkey-exp-admin-api ezkey-exp-auth-api ezkey-exp-integration-api ezkey-exp-demo-login ezkey-exp-connector-smtp ezkey-exp-migration; do
  L=$(docker logs "$c" 2>&1 || true)
  printf '%s: started=%s #737(Using generated security password)=%s ERROR=%s WARN=%s audit-hmac-init=%s rate-limit-guard=%s\n' "$c" \
    "$(docker inspect --format '{{.State.StartedAt}}' "$c" 2>/dev/null | cut -c1-19 || echo n/a)" \
    "$(grep -c 'Using generated security password' <<<"$L" || true)" \
    "$(grep -c ' ERROR ' <<<"$L" || true)" \
    "$(grep -c ' WARN ' <<<"$L" || true)" \
    "$(grep -c 'Audit HMAC integrity signing initialized' <<<"$L" || true)" \
    "$(grep -ciE 'require-rate-limits|RequireRateLimits|rate.limit.*(guard|required)' <<<"$L" || true)"
done
docker logs ezkey-exp-admin-api 2>&1 | grep ' WARN ' \
  | sed -E 's/^.*WARN [0-9]+ --- \[[^]]*\] \[[^]]*\] //' | cut -c1-160 | sort | uniq -c | head -8 || true

#!/usr/bin/env bash
# Host: secret-like line counts in container logs (should be 0). Not a guard.
set -euo pipefail
docker logs ezkey-exp-auth-api 2>&1 | grep ' WARN ' \
  | sed -E 's/^.*WARN [0-9]+ --- \[[^]]*\] \[[^]]*\] //' | cut -c1-110 | sort | uniq -c | sort -rn | head -6 || true
for c in ezkey-exp-admin-api ezkey-exp-auth-api ezkey-exp-integration-api ezkey-exp-demo-login ezkey-exp-connector-smtp; do
  printf '%s secret-like lines (password=|secret=|DECOY_KEY=|CRYPTO_PASSWORD|BEGIN PRIVATE): %s\n' "$c" \
    "$(docker logs "$c" 2>&1 | grep -ciE 'password=|secret=|decoy_key=|crypto_password|BEGIN (RSA |EC )?PRIVATE' || true)"
done

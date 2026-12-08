#!/usr/bin/env bash
# Local public smoke (not a guard). Wait until all APIs are healthy first.
# Expected: 401 403 401 200 then Admin UI 200 200.
set -euo pipefail
for u in \
  https://admin-api.ezkey.online/ \
  https://auth-api.ezkey.online/ \
  https://integration-api.ezkey.online/ \
  https://demo-login.ezkey.online/healthz \
  https://admin-ui.ezkey.online/ \
  https://admin-ui.ezkey.online/login
do
  printf '%s ' "$u"
  curl -sS -o /dev/null -w '%{http_code}\n' "$u"
done
echo "expected: 401 403 401 200 200 200"

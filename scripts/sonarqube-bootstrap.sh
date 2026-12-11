#!/usr/bin/env bash
# One-time local bootstrap: wait until SonarQube is UP, replace the default
# admin password, and write an analysis token under logs/sonarqube/ (gitignored).
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
BASE_URL="${SONAR_HOST_URL:-http://127.0.0.1:9000}"
SECRET_DIR="${ROOT}/logs/sonarqube"
PASSWORD_FILE="${SECRET_DIR}/admin-password"
TOKEN_FILE="${SECRET_DIR}/token"

mkdir -p "${SECRET_DIR}"
chmod 700 "${SECRET_DIR}"

echo "Waiting for ${BASE_URL} to report UP..."
status=""
for _ in $(seq 1 60); do
  # Capture then parse: avoid curl|python (Scorecard PinnedDependencies downloadThenRun).
  response="$(curl -sf "${BASE_URL}/api/system/status" 2>/dev/null || true)"
  if [[ -n "${response}" ]]; then
    status="$(printf '%s' "${response}" | python3 -c 'import json,sys; print(json.load(sys.stdin).get("status",""))' || true)"
  else
    status=""
  fi
  if [[ "${status}" == "UP" ]]; then
    break
  fi
  sleep 5
done

if [[ "${status}" != "UP" ]]; then
  echo "sonarqube-bootstrap.sh: server did not reach UP (last status: ${status:-none})" >&2
  echo "Check: ./scripts/sonarqube-up.sh logs" >&2
  exit 1
fi

if [[ ! -f "${PASSWORD_FILE}" ]]; then
  password="EzkeySonarLocal-$(openssl rand -hex 8)!"
  curl -sf -u admin:admin -X POST \
    "${BASE_URL}/api/users/change_password" \
    --data-urlencode "login=admin" \
    --data-urlencode "previousPassword=admin" \
    --data-urlencode "password=${password}" \
    >/dev/null
  printf '%s' "${password}" >"${PASSWORD_FILE}"
  chmod 600 "${PASSWORD_FILE}"
  echo "Admin password stored in ${PASSWORD_FILE}"
else
  password="$(cat "${PASSWORD_FILE}")"
  echo "Reusing existing admin password file."
fi

if [[ -f "${TOKEN_FILE}" ]]; then
  echo "Analysis token already present at ${TOKEN_FILE}"
  exit 0
fi

token_name="ezkey-mac-scan-$(date +%Y%m%d)"
response="$(curl -sf -u "admin:${password}" -X POST \
  "${BASE_URL}/api/user_tokens/generate" \
  --data-urlencode "name=${token_name}")"
printf '%s' "${response}" | python3 -c 'import json,sys; print(json.load(sys.stdin)["token"])' >"${TOKEN_FILE}"
chmod 600 "${TOKEN_FILE}"
echo "Analysis token stored in ${TOKEN_FILE}"
echo "Next: ./scripts/sonarqube-scan.sh"

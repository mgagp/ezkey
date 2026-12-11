#!/usr/bin/env bash
# Compile the Java production modules and publish one SonarQube analysis.
# test-compile (tests are not executed) so the Java analyzer sees bytecode.
# A sonar goal alone parses sources and then warns that binaries are missing.
# Pass 1 scope is documented in product-docs/global/hygiene/sonarqube/README.md.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "${ROOT}"

TOKEN_FILE="${ROOT}/logs/sonarqube/token"
BASE_URL="${SONAR_HOST_URL:-http://127.0.0.1:9000}"
PLUGIN_VERSION="${SONAR_MAVEN_PLUGIN_VERSION:-5.9.0.7382}"
MODULES="ezkey-core,ezkey-core-security,ezkey-admin-api,ezkey-auth-api,ezkey-integration-api,ezkey-crypto-api"

if [[ ! -f "${TOKEN_FILE}" ]]; then
  echo "sonarqube-scan.sh: missing ${TOKEN_FILE}" >&2
  echo "Run ./scripts/sonarqube-bootstrap.sh first." >&2
  exit 1
fi

# Capture then parse: avoid curl|python (Scorecard PinnedDependencies downloadThenRun).
response="$(curl -sf "${BASE_URL}/api/system/status")"
status="$(printf '%s' "${response}" | python3 -c 'import json,sys; print(json.load(sys.stdin).get("status",""))')"
if [[ "${status}" != "UP" ]]; then
  echo "sonarqube-scan.sh: SonarQube status is ${status}. Run ./scripts/sonarqube-up.sh up" >&2
  exit 1
fi

mvn -DskipTests \
  -pl "${MODULES}" \
  -am \
  test-compile \
  "org.sonarsource.scanner.maven:sonar-maven-plugin:${PLUGIN_VERSION}:sonar" \
  -Dsonar.host.url="${BASE_URL}" \
  -Dsonar.token="$(cat "${TOKEN_FILE}")" \
  -Dsonar.projectKey=ezkey \
  -Dsonar.projectName=Ezkey \
  -Dsonar.exclusions='**/node_modules/**,**/build/**,**/dist/**,**/generated/**,**/*Generated.java'

echo "Analysis submitted. UI: ${BASE_URL}/dashboard?id=ezkey"
echo "The curated shortlist is a follow-up, after this payload is real."

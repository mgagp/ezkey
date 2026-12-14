#!/usr/bin/env bash
# Offline unit tests for the Playwright image gate and its fixer:
#   ./scripts/sync-playwright-image.test.sh
# Runs check-playwright-image.sh and sync-playwright-image.sh against throwaway fixtures; the
# registry is a fake `curl` first on PATH, so no network and no real Dockerfile is touched.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
CHECK="${ROOT}/scripts/check-playwright-image.sh"
SYNC="${ROOT}/scripts/sync-playwright-image.sh"

WORK="$(mktemp -d)"
trap 'rm -rf "${WORK}"' EXIT
mkdir -p "${WORK}/bin"

OLD_DIGEST="sha256:$(printf 'a%.0s' {1..64})"
NEW_DIGEST="sha256:$(printf 'b%.0s' {1..64})"

# Fake registry: FAKE_CURL_MODE picks the answer; every call is logged to FAKE_CURL_LOG.
cat >"${WORK}/bin/curl" <<'FAKE'
#!/usr/bin/env bash
echo "$*" >>"${FAKE_CURL_LOG}"
case "${FAKE_CURL_MODE:-index}" in
  index)
    printf 'HTTP/2 200\r\ncontent-type: application/vnd.oci.image.index.v1+json\r\ndocker-content-digest: %s\r\n\r\n' "${FAKE_CURL_DIGEST}" ;;
  manifest)
    printf 'HTTP/2 200\r\ncontent-type: application/vnd.oci.image.manifest.v1+json\r\ndocker-content-digest: %s\r\n\r\n' "${FAKE_CURL_DIGEST}" ;;
  notfound)
    printf 'HTTP/2 404\r\ncontent-type: application/json\r\n\r\n' ;;
  baddigest)
    printf 'HTTP/2 200\r\ncontent-type: application/vnd.oci.image.index.v1+json\r\ndocker-content-digest: sha256:nothex\r\n\r\n' ;;
  unreachable)
    echo "curl: (6) Could not resolve host" >&2
    exit 6 ;;
esac
FAKE
chmod +x "${WORK}/bin/curl"

failures=0
pass() { echo "PASS: $1"; }
fail() {
  echo "FAIL: $1" >&2
  failures=$((failures + 1))
}
assert_eq() {
  if [[ "$2" != "$3" ]]; then
    fail "$1: got '$2' expected '$3'"
  else
    pass "$1"
  fi
}

# write_fixtures <locked version> <image version> [suffix]: fresh Dockerfile and lockfile.
write_fixtures() {
  local locked="$1" image="$2" suffix="${3:-noble}"
  cat >"${WORK}/Dockerfile" <<EOF
# header comment kept as is
FROM mcr.microsoft.com/playwright:v${image}-${suffix}@${OLD_DIGEST}

WORKDIR /work
RUN echo "body kept as is"
EOF
  cat >"${WORK}/package-lock.json" <<EOF
{
  "name": "fixture",
  "packages": {
    "node_modules/@playwright/test": {
      "version": "${locked}",
      "dev": true
    },
    "node_modules/playwright": {
      "version": "9.9.9"
    }
  }
}
EOF
  : >"${WORK}/curl.log"
}

# run <script> [mode] [digest]: runs a script on the fixtures; sets OUT and RC.
run() {
  local script="$1" mode="${2:-index}" digest="${3:-${NEW_DIGEST}}"
  set +e
  OUT="$(
    EZKEY_PLAYWRIGHT_DOCKERFILE="${WORK}/Dockerfile" \
      EZKEY_PLAYWRIGHT_LOCK="${WORK}/package-lock.json" \
      PATH="${WORK}/bin:${PATH}" \
      FAKE_CURL_MODE="${mode}" FAKE_CURL_DIGEST="${digest}" FAKE_CURL_LOG="${WORK}/curl.log" \
      bash "${script}" 2>&1
  )"
  RC=$?
  set -e
}

assert_unchanged_dockerfile() {
  local label="$1"
  assert_eq "${label}: Dockerfile untouched" "$(grep '^FROM ' "${WORK}/Dockerfile")" "FROM mcr.microsoft.com/playwright:v1.2.3-noble@${OLD_DIGEST}"
}

# --- gate ---------------------------------------------------------------------------------
write_fixtures 1.2.3 1.2.3
run "${CHECK}"
assert_eq "gate passes when image and lockfile match" "${RC}" "0"

write_fixtures 1.2.4 1.2.3
run "${CHECK}"
assert_eq "gate fails on a mismatch" "${RC}" "1"
if [[ "${OUT}" == *"run ./scripts/sync-playwright-image.sh"* ]]; then
  pass "gate error names the fixer"
else
  fail "gate error should name the fixer: ${OUT}"
fi

write_fixtures 1.2.3 1.2.3
sed -i.bak 's|node_modules/@playwright/test|node_modules/@playwright/other|' "${WORK}/package-lock.json"
run "${CHECK}"
assert_eq "gate fails when the lockfile has no @playwright/test" "${RC}" "1"
if [[ "${OUT}" == *"Could not read both versions"* ]]; then
  pass "gate error separates an unreadable pin from a mismatch"
else
  fail "gate error should say it could not read both versions: ${OUT}"
fi

# --- fixer --------------------------------------------------------------------------------
write_fixtures 1.2.4 1.2.3
run "${SYNC}"
assert_eq "sync succeeds on a lagging image" "${RC}" "0"
assert_eq "sync writes tag and digest together" \
  "$(grep '^FROM ' "${WORK}/Dockerfile")" "FROM mcr.microsoft.com/playwright:v1.2.4-noble@${NEW_DIGEST}"
assert_eq "sync touches only the FROM line" \
  "$(grep -v '^FROM ' "${WORK}/Dockerfile")" \
  "$(printf '# header comment kept as is\n\nWORKDIR /work\nRUN echo "body kept as is"')"
if grep -q 'manifests/v1.2.4-noble' "${WORK}/curl.log"; then
  pass "sync asks the registry for the locked tag with the existing suffix"
else
  fail "registry should be asked for v1.2.4-noble: $(cat "${WORK}/curl.log")"
fi
run "${CHECK}"
assert_eq "gate passes after the sync" "${RC}" "0"

# The registry is fixed: no environment variable may redirect where the digest comes from.
write_fixtures 1.2.4 1.2.3
EZKEY_PLAYWRIGHT_REGISTRY_URL="https://registry.invalid/v2/x" run "${SYNC}"
if grep -q 'https://mcr.microsoft.com/v2/playwright/manifests/v1.2.4-noble' "${WORK}/curl.log" &&
  ! grep -q 'registry.invalid' "${WORK}/curl.log"; then
  pass "registry host cannot be overridden from the environment"
else
  fail "the registry must stay mcr.microsoft.com: $(cat "${WORK}/curl.log")"
fi

write_fixtures 1.2.4 1.2.3 noble-arm
run "${SYNC}"
assert_eq "sync keeps a non-default distro suffix" \
  "$(grep '^FROM ' "${WORK}/Dockerfile" | sed 's/@.*//')" "FROM mcr.microsoft.com/playwright:v1.2.4-noble-arm"

write_fixtures 1.2.3 1.2.3
before="$(cat "${WORK}/Dockerfile")"
run "${SYNC}"
assert_eq "sync is a no-op when already in sync" "${RC}" "0"
assert_eq "no-op leaves the file byte-identical" "$(cat "${WORK}/Dockerfile")" "${before}"
assert_eq "no-op makes no network call" "$(wc -c <"${WORK}/curl.log" | tr -d ' ')" "0"

# A lagging image that the registry cannot serve must stay untouched, with a reason.
write_fixtures 1.2.4 1.2.3
run "${SYNC}" notfound
assert_eq "sync refuses an unpublished tag" "${RC}" "1"
if [[ "${OUT}" == *"no v1.2.4-noble yet"* ]]; then pass "unpublished tag is reported as a retry-later"; else fail "expected a retry-later message: ${OUT}"; fi
assert_unchanged_dockerfile "unpublished tag"

write_fixtures 1.2.4 1.2.3
run "${SYNC}" manifest
assert_eq "sync refuses a single-arch manifest" "${RC}" "1"
assert_unchanged_dockerfile "single manifest"

write_fixtures 1.2.4 1.2.3
run "${SYNC}" baddigest
assert_eq "sync refuses a malformed digest" "${RC}" "1"
assert_unchanged_dockerfile "malformed digest"

write_fixtures 1.2.4 1.2.3
run "${SYNC}" unreachable
assert_eq "sync fails cleanly when the registry is unreachable" "${RC}" "1"
assert_unchanged_dockerfile "unreachable registry"

write_fixtures 1.2.4 1.2.3
printf 'FROM mcr.microsoft.com/playwright:v1.2.3-noble AS second\n' >>"${WORK}/Dockerfile"
run "${SYNC}"
assert_eq "sync refuses a Dockerfile with two Playwright FROM lines" "${RC}" "1"

write_fixtures 1.2.3 1.2.3
sed -i.bak 's|"version": "1.2.3"|"version": "1.2.3; rm -rf"|' "${WORK}/package-lock.json"
run "${SYNC}"
assert_eq "sync refuses a lockfile version that is not plain digits" "${RC}" "1"

if [[ "${failures}" -ne 0 ]]; then
  echo "sync-playwright-image.test.sh FAILED (${failures})" >&2
  exit 1
fi
echo "sync-playwright-image.test.sh passed"

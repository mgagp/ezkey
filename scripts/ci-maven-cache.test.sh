#!/usr/bin/env bash
# Unit checks for the runner Maven cache contract (#1829).
#   ./scripts/ci-maven-cache.test.sh
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SCRIPT="${ROOT}/scripts/ci-maven-cache.sh"
failures=0

assert_eq() {
  local label="$1"
  local actual="$2"
  local expected="$3"
  if [[ "${actual}" != "${expected}" ]]; then
    echo "FAIL: ${label}: got '${actual}' expected '${expected}'" >&2
    failures=$((failures + 1))
  else
    echo "PASS: ${label}"
  fi
}

assert_contains() {
  local label="$1"
  local haystack="$2"
  local needle="$3"
  if [[ "${haystack}" != *"${needle}"* ]]; then
    echo "FAIL: ${label}: missing '${needle}'" >&2
    failures=$((failures + 1))
  else
    echo "PASS: ${label}"
  fi
}

field() {
  local text="$1"
  local key="$2"
  printf '%s\n' "${text}" | awk -F= -v k="${key}" '$1 == k { print substr($0, length(k) + 2); exit }'
}

unset GH_TOKEN GITHUB_STEP_SUMMARY || true

tmp="$(mktemp -d)"
trap 'rm -rf "${tmp}"' EXIT

# Key: jenkins POMs are ignored; other POM content is not; the prefix is stable.
key_root="${tmp}/tree"
mkdir -p "${key_root}/ezkey-jenkins/mod" "${key_root}/ezkey-core" "${key_root}/target/generated"
printf '%s\n' '<project>root</project>' >"${key_root}/pom.xml"
printf '%s\n' '<project>jenkins</project>' >"${key_root}/ezkey-jenkins/mod/pom.xml"
printf '%s\n' '<project>core</project>' >"${key_root}/ezkey-core/pom.xml"
printf '%s\n' '<project>generated</project>' >"${key_root}/target/generated/pom.xml"

key_out="$(MAVEN_KEY_ROOT="${key_root}" RUNNER_OS=Linux bash "${SCRIPT}" key)"
hash1="$(field "${key_out}" hash)"
assert_eq "prefix" "$(field "${key_out}" prefix)" "maven-backend-Linux-v1-"
assert_eq "key joins prefix and hash" "$(field "${key_out}" key)" "maven-backend-Linux-v1-${hash1}"
hash_again="$(field "$(MAVEN_KEY_ROOT="${key_root}" RUNNER_OS=Linux bash "${SCRIPT}" key)" hash)"
assert_eq "key is stable" "${hash_again}" "${hash1}"

printf '%s\n' '<project>jenkins-2</project>' >"${key_root}/ezkey-jenkins/mod/pom.xml"
hash_jenkins="$(field "$(MAVEN_KEY_ROOT="${key_root}" RUNNER_OS=Linux bash "${SCRIPT}" key)" hash)"
assert_eq "ezkey-jenkins pom is not part of the key" "${hash_jenkins}" "${hash1}"

printf '%s\n' '<project>generated-2</project>' >"${key_root}/target/generated/pom.xml"
hash_target="$(field "$(MAVEN_KEY_ROOT="${key_root}" RUNNER_OS=Linux bash "${SCRIPT}" key)" hash)"
assert_eq "target pom is not part of the key" "${hash_target}" "${hash1}"

printf '%s\n' '<project>core-2</project>' >"${key_root}/ezkey-core/pom.xml"
hash_core="$(field "$(MAVEN_KEY_ROOT="${key_root}" RUNNER_OS=Linux bash "${SCRIPT}" key)" hash)"
if [[ "${hash_core}" == "${hash1}" ]]; then
  echo "FAIL: reactor pom change did not move the key" >&2
  failures=$((failures + 1))
else
  echo "PASS: reactor pom change moves the key"
fi

# prepare-save strips reactor artifacts and failed transfers, keeps provenance.
repo="${tmp}/m2"
mkdir -p "${repo}/org/ezkey/core" "${repo}/org/apache/commons/commons-lang3/3.18.0"
printf '%s\n' 'reactor' >"${repo}/org/ezkey/core/core.jar"
printf '%s\n' 'lib' >"${repo}/org/apache/commons/commons-lang3/3.18.0/commons-lang3-3.18.0.jar"
printf '%s\n' 'fail' >"${repo}/org/apache/commons/commons-lang3/3.18.0/commons-lang3-3.18.0.jar.lastUpdated"
printf '%s\n' 'part' >"${repo}/org/apache/commons/commons-lang3/3.18.0/commons-lang3-3.18.0.jar.part"
printf '%s\n' 'central' >"${repo}/org/apache/commons/commons-lang3/3.18.0/_remote.repositories"
MAVEN_REPO="${repo}" bash "${SCRIPT}" prepare-save >/dev/null
if [[ -e "${repo}/org/ezkey" ]]; then
  echo "FAIL: org/ezkey was saved" >&2
  failures=$((failures + 1))
else
  echo "PASS: org/ezkey removed"
fi
if [[ -e "${repo}/org/apache/commons/commons-lang3/3.18.0/commons-lang3-3.18.0.jar.lastUpdated" ||
  -e "${repo}/org/apache/commons/commons-lang3/3.18.0/commons-lang3-3.18.0.jar.part" ]]; then
  echo "FAIL: failed-transfer marker remains" >&2
  failures=$((failures + 1))
else
  echo "PASS: failed-transfer markers removed"
fi
if [[ ! -f "${repo}/org/apache/commons/commons-lang3/3.18.0/_remote.repositories" ||
  ! -f "${repo}/org/apache/commons/commons-lang3/3.18.0/commons-lang3-3.18.0.jar" ]]; then
  echo "FAIL: provenance or the downloaded jar was removed" >&2
  failures=$((failures + 1))
else
  echo "PASS: provenance and the downloaded jar kept"
fi

empty="${tmp}/empty-m2"
mkdir -p "${empty}/org/apache"
if MAVEN_REPO="${empty}" bash "${SCRIPT}" prepare-save >/dev/null 2>"${tmp}/empty.err"; then
  echo "FAIL: prepare-save accepted a repository with no provenance" >&2
  failures=$((failures + 1))
else
  echo "PASS: prepare-save refuses a repository with no provenance"
fi

# Step evidence: additions, Central lines, 429, retry.
work="${tmp}/work"
mkdir -p "${work}"
export MAVEN_REPO="${work}" RUNNER_TEMP="${tmp}/rt"
mkdir -p "${RUNNER_TEMP}"
set +e
run_out="$(
  bash "${SCRIPT}" run sample -- bash -c '
    mkdir -p "$MAVEN_REPO/org/example/a" "$MAVEN_REPO/org/cyclonedx/maven/2.9.3" "$MAVEN_REPO/org/ezkey/hidden"
    echo jar > "$MAVEN_REPO/org/example/a/a-1.jar"
    echo pom > "$MAVEN_REPO/org/example/a/a-1.pom"
    echo cdx > "$MAVEN_REPO/org/cyclonedx/maven/2.9.3/cyclonedx-maven-plugin-2.9.3.jar"
    echo hidden > "$MAVEN_REPO/org/ezkey/hidden/hidden.jar"
    echo "Downloading from central: https://repo.maven.apache.org/maven2/org/example/a/a-1.jar"
    echo "Downloaded from central: https://repo.maven.apache.org/maven2/org/example/a/a-1.jar"
    echo "Downloading from central: https://repo.maven.apache.org/maven2/org/example/a/a-1.pom"
    echo "Downloading from central: https://repo.maven.apache.org/maven2/org/example/maven-metadata.xml"
    echo "Downloading from central: https://repo.maven.apache.org/maven2/.meta/prefixes.txt"
    echo "[WARNING] Could not transfer artifact org.example:a:jar:1 from/to central (https://repo.maven.apache.org/maven2): status code: 429, reason phrase: Too Many Requests (429)"
    echo "Retrying request, waiting 5000 ms"
    echo "[WARNING] GET request to https://repo.maven.apache.org/maven2/.meta/prefixes.txt failed (attempt 1 of 4) due to status 429. Retrying in 5000 ms"
  '
)"
run_status=$?
set -e
assert_eq "sample command status" "${run_status}" "0"
evidence="$(printf '%s\n' "${run_out}" | awk '/^EVIDENCE kind=step / { print; exit }')"
assert_contains "jar addition" "${evidence}" "jar_added=2"
assert_contains "pom addition" "${evidence}" "pom_added=1"
assert_contains "cyclonedx addition" "${evidence}" "cyclonedx_added=1"
assert_contains "jar GET" "${evidence}" "jar_get=1"
assert_contains "pom GET" "${evidence}" "pom_get=1"
assert_contains "metadata GET" "${evidence}" "metadata_get=1"
assert_contains "prefixes GET" "${evidence}" "prefixes_get=1"
assert_contains "429" "${evidence}" "http_429=2"
assert_contains "retry" "${evidence}" "retries=2"
assert_contains "could not transfer" "${evidence}" "could_not_transfer=1"
if printf '%s\n' "${run_out}" | grep -q 'org/ezkey/hidden'; then
  echo "FAIL: org/ezkey path was reported as an external addition" >&2
  failures=$((failures + 1))
else
  echo "PASS: org/ezkey is not an external addition"
fi

# Writer gate.
decision() {
  env -u GH_TOKEN ROLE="${1}" EVENT_NAME="${2}" REF="${3}" REPOSITORY="${4}" CACHE_HIT="${5}" \
    CACHE_PROOF="${6}" HEAD_SHA="${7}" PUSH_AFTER="${8}" \
    bash "${SCRIPT}" writer-decision 2>/dev/null
}

assert_eq "pull request does not save" \
  "$(field "$(decision writer pull_request refs/heads/main mgagp/ezkey false off abc abc)" save)" \
  "false"
assert_eq "feature ref does not save" \
  "$(field "$(decision writer push refs/heads/feature mgagp/ezkey false off abc abc)" save)" \
  "false"
assert_eq "exact hit does not save" \
  "$(field "$(decision writer push refs/heads/main mgagp/ezkey true off abc abc)" save)" \
  "false"
assert_eq "main miss saves" \
  "$(field "$(decision writer push refs/heads/main mgagp/ezkey false off abc abc)" save)" \
  "true"
assert_eq "sha mismatch does not save" \
  "$(field "$(decision writer push refs/heads/main mgagp/ezkey false off abc def)" save)" \
  "false"
assert_eq "schedule miss saves" \
  "$(field "$(decision writer schedule refs/heads/main mgagp/ezkey false off abc "")" save)" \
  "true"
assert_eq "proof mode does not save" \
  "$(field "$(decision writer workflow_dispatch refs/heads/main mgagp/ezkey false cold abc "")" save)" \
  "false"
assert_eq "reader does not save" \
  "$(field "$(decision reader push refs/heads/main mgagp/ezkey false off abc abc)" save)" \
  "false"
assert_eq "other repository does not save" \
  "$(field "$(decision writer push refs/heads/main elsewhere/ezkey false off abc abc)" save)" \
  "false"

# Restore classification.
restore_line() {
  MAVEN_CACHE_KEY="$1" MAVEN_CACHE_MATCHED="$2" MAVEN_CACHE_HIT="$3" MAVEN_CACHE_PROOF="$4" \
    MAVEN_REPO="${work}" \
    bash "${SCRIPT}" report-restore
}
assert_contains "exact restore" \
  "$(restore_line maven-backend-Linux-v1-aaa maven-backend-Linux-v1-aaa true off)" \
  "result=exact"
assert_contains "fallback restore" \
  "$(restore_line maven-backend-Linux-v1-bbb maven-backend-Linux-v1-aaa false off)" \
  "result=fallback"
assert_contains "miss restore" \
  "$(restore_line maven-backend-Linux-v1-bbb "" false off)" \
  "result=miss"
assert_contains "cold skips restore" \
  "$(restore_line maven-backend-Linux-v1-bbb "" "" cold)" \
  "result=skipped"

set +e
MAVEN_ARGS="-ntp" bash "${SCRIPT}" run hidden-transfer -- true >/dev/null 2>&1
ntp_status=$?
set -e
unset MAVEN_ARGS
assert_eq "hidden transfer progress is refused" "${ntp_status}" "1"

if [[ "${failures}" -ne 0 ]]; then
  echo "${failures} failed" >&2
  exit 1
fi
echo "ci-maven-cache.test.sh: all passed"

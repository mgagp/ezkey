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

# Keep fixture restores and counters out of the real job environment.
unset GITHUB_ENV GITHUB_WORKFLOW_REF MAVEN_ARGS EZKEY_MAVEN_REQUESTS
mkdir -p "$tmp/bin"
cat >"$tmp/bin/mvn" <<'STUB'
#!/usr/bin/env bash
if [[ "$*" == "-B -v" ]]; then
  echo "Apache Maven ${TEST_MAVEN:-3.10.0}"
  echo "Java version: ${TEST_JAVA:-25}.0.2, vendor: test"
else
  echo "args=$MAVEN_ARGS" >>"$RUNNER_TEMP/invocations"
  echo "${TEST_LOG:-}"
  exit "${TEST_STATUS:-0}"
fi
STUB
chmod +x "$tmp/bin/mvn"
export PATH="$tmp/bin:$PATH"

python3 - "$ROOT/scripts/ci-maven-settings.xml" <<'PY'
import sys
import xml.etree.ElementTree as ET

mirrors = ET.parse(sys.argv[1]).findall(".//{*}mirror")
assert len(mirrors) == 1
mirror = mirrors[0]
assert mirror.findtext("{*}mirrorOf") == "*"
assert mirror.findtext("{*}id") == "central"
assert mirror.findtext("{*}url") == "https://repo.maven.apache.org/maven2"
PY

# Key: jenkins POMs are ignored; other POM content is not; the prefix is stable.
key_root="${tmp}/tree"
mkdir -p "${key_root}/ezkey-jenkins/mod" "${key_root}/ezkey-core" "${key_root}/target/generated"
printf '%s\n' '<project>root</project>' >"${key_root}/pom.xml"
printf '%s\n' '<project>jenkins</project>' >"${key_root}/ezkey-jenkins/mod/pom.xml"
printf '%s\n' '<project>core</project>' >"${key_root}/ezkey-core/pom.xml"
printf '%s\n' '<project>generated</project>' >"${key_root}/target/generated/pom.xml"

mkdir -p "$key_root/scripts"
cp "$ROOT/scripts/ci-maven-settings.xml" "$key_root/scripts/"
key_out="$(MAVEN_KEY_ROOT="${key_root}" RUNNER_OS=Linux bash "${SCRIPT}" key)"
hash1="$(field "${key_out}" hash)"
assert_eq "prefix" "$(field "${key_out}" prefix)" "maven-backend-Linux-v1-"
assert_eq "key joins prefix and hash" "$(field "${key_out}" key)" "maven-backend-Linux-v1-mvn3.10.0-jdk25-${hash1}"
assert_contains "Maven upgrade misses" "$(TEST_MAVEN=3.10.1 MAVEN_KEY_ROOT="$key_root" bash "$SCRIPT" key)" "mvn3.10.1-jdk25-"
assert_contains "JDK upgrade misses" "$(TEST_JAVA=26 MAVEN_KEY_ROOT="$key_root" bash "$SCRIPT" key)" "mvn3.10.0-jdk26-"
hash_again="$(field "$(MAVEN_KEY_ROOT="${key_root}" RUNNER_OS=Linux bash "${SCRIPT}" key)" hash)"
assert_eq "key is stable" "${hash_again}" "${hash1}"

printf '%s\n' '<project>jenkins-2</project>' >"${key_root}/ezkey-jenkins/mod/pom.xml"
hash_jenkins="$(field "$(MAVEN_KEY_ROOT="${key_root}" RUNNER_OS=Linux bash "${SCRIPT}" key)" hash)"
assert_eq "ezkey-jenkins pom is not part of the key" "${hash_jenkins}" "${hash1}"

printf '%s\n' '<project>generated-2</project>' >"${key_root}/target/generated/pom.xml"
hash_target="$(field "$(MAVEN_KEY_ROOT="${key_root}" RUNNER_OS=Linux bash "${SCRIPT}" key)" hash)"
assert_eq "target pom is not part of the key" "${hash_target}" "${hash1}"

mkdir -p "${key_root}/scripts/lib/fixtures/session-cookie-names/sample"
printf '%s\n' '<project>fixture</project>' >"${key_root}/scripts/lib/fixtures/session-cookie-names/sample/pom.xml"
hash_fixture="$(field "$(MAVEN_KEY_ROOT="${key_root}" RUNNER_OS=Linux bash "${SCRIPT}" key)" hash)"
assert_eq "fixture pom is not part of the key" "${hash_fixture}" "${hash1}"

mkdir -p "${key_root}/docker" \
  "${key_root}/ezkey-connectors/ezkey-connector-mock" \
  "${key_root}/ezkey-connectors/ezkey-connector-smtp" \
  "${key_root}/scripts"
printf '%s\n' 'FROM maven:3.10.0-eclipse-temurin-25@sha256:abc AS build' >"${key_root}/docker/Dockerfile"
printf '%s\n' 'FROM mock' >"${key_root}/ezkey-connectors/ezkey-connector-mock/Dockerfile"
printf '%s\n' 'FROM smtp' >"${key_root}/ezkey-connectors/ezkey-connector-smtp/Dockerfile"
printf '%s\n' 'warm' >"${key_root}/scripts/ci-warm-docker-maven-repo.sh"
docker_out="$(MAVEN_CACHE_FAMILY=docker MAVEN_KEY_ROOT="${key_root}" RUNNER_OS=Linux bash "${SCRIPT}" key)"
docker_hash="$(field "${docker_out}" hash)"
assert_eq "docker prefix" "$(field "${docker_out}" prefix)" "maven-docker-Linux-v1-"
assert_eq "docker key joins prefix and hash" "$(field "${docker_out}" key)" "maven-docker-Linux-v1-mvn3.10.0-jdk25-${docker_hash}"
backend_after_docker_files="$(field "$(MAVEN_KEY_ROOT="${key_root}" RUNNER_OS=Linux bash "${SCRIPT}" key)" hash)"
assert_eq "docker files do not move the backend key" "${backend_after_docker_files}" "${hash1}"
printf '%s\n' 'FROM mock-2' >"${key_root}/ezkey-connectors/ezkey-connector-mock/Dockerfile"
docker_hash_moved="$(field "$(MAVEN_CACHE_FAMILY=docker MAVEN_KEY_ROOT="${key_root}" RUNNER_OS=Linux bash "${SCRIPT}" key)" hash)"
if [[ "${docker_hash_moved}" == "${docker_hash}" ]]; then
  echo "FAIL: connector Dockerfile change did not move the docker key" >&2
  failures=$((failures + 1))
else
  echo "PASS: connector Dockerfile change moves the docker key"
fi
backend_after_dockerfile="$(field "$(MAVEN_KEY_ROOT="${key_root}" RUNNER_OS=Linux bash "${SCRIPT}" key)" hash)"
assert_eq "connector Dockerfile does not move the backend key" "${backend_after_dockerfile}" "${hash1}"

# Jenkins family (#1874): every pom.xml, ezkey-jenkins included, plus the lab files.
jenkins_key() { MAVEN_CACHE_FAMILY=jenkins MAVEN_KEY_ROOT="${key_root}" RUNNER_OS=Linux bash "${SCRIPT}" key 2>&1; }
missing_out="$(jenkins_key || true)"
assert_contains "jenkins key fails when a lab file is missing" "${missing_out}" "jenkins cache key is missing ezkey-jenkins/maven-settings.xml"
mkdir -p "${key_root}/ezkey-jenkins/maven" "${key_root}/ezkey-jenkins/docker" "${key_root}/ezkey-jenkins/scripts"
printf '%s\n' 'settings' >"${key_root}/ezkey-jenkins/maven-settings.xml"
printf '%s\n' 'sdk' >"${key_root}/ezkey-jenkins/maven/ezkey-sdk-standalone.pom"
printf '%s\n' 'FROM maven' >"${key_root}/ezkey-jenkins/docker/Dockerfile.plugin-build"
printf '%s\n' 'test' >"${key_root}/ezkey-jenkins/scripts/ci-plugin-test.sh"
jenkins_out="$(jenkins_key)"
jenkins_hash="$(field "${jenkins_out}" hash)"
assert_eq "jenkins prefix" "$(field "${jenkins_out}" prefix)" "maven-jenkins-Linux-v1-"
assert_eq "jenkins key joins prefix and hash" "$(field "${jenkins_out}" key)" "maven-jenkins-Linux-v1-${jenkins_hash}"
printf '%s\n' '<project>jenkins-3</project>' >"${key_root}/ezkey-jenkins/mod/pom.xml"
jenkins_hash_pom="$(field "$(jenkins_key)" hash)"
printf '%s\n' 'FROM maven-2' >"${key_root}/ezkey-jenkins/docker/Dockerfile.plugin-build"
jenkins_hash_image="$(field "$(jenkins_key)" hash)"
if [[ "${jenkins_hash_pom}" != "${jenkins_hash}" && "${jenkins_hash_image}" != "${jenkins_hash_pom}" ]]; then
  echo "PASS: a jenkins POM or the pinned image moves the jenkins key"
else
  echo "FAIL: a jenkins POM or the pinned image did not move the jenkins key" >&2
  failures=$((failures + 1))
fi
backend_after_jenkins="$(field "$(MAVEN_KEY_ROOT="${key_root}" RUNNER_OS=Linux bash "${SCRIPT}" key)" hash)"
assert_eq "jenkins files do not move the backend key" "${backend_after_jenkins}" "${hash1}"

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
printf '%s\n' 'lib.jar>central=' >"${repo}/org/apache/commons/commons-lang3/3.18.0/_remote.repositories"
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
    echo "Loading prefixes from https://repo.maven.apache.org/maven2/.meta/prefixes.txt"
    echo "[WARNING] Could not transfer metadata /.meta/prefixes.txt from/to MavenFeed (https://example.org): HTTP Status: 401"
    echo "Downloading from mavenfeed: https://red-gate.example/org/example/a/a-1.jar"
  '
)"
run_status=$?
set -e
assert_eq "sample command status" "${run_status}" "0"
evidence="$(printf '%s\n' "${run_out}" | awk '/^EVIDENCE kind=step / { print; exit }')"
assert_contains "all request lines including GET retries and prefix loads" "$evidence" "requests=8 job_requests=8"
assert_contains "jar addition" "${evidence}" "jar_added=2"
assert_contains "pom addition" "${evidence}" "pom_added=1"
assert_contains "cyclonedx addition" "${evidence}" "cyclonedx_added=1"
assert_contains "jar GET" "${evidence}" "jar_get=1"
assert_contains "pom GET" "${evidence}" "pom_get=1"
assert_contains "metadata GET" "${evidence}" "metadata_get=1"
assert_contains "prefixes GET" "${evidence}" "prefixes_get=1"
assert_contains "429" "${evidence}" "http_429=2"
assert_contains "retry" "${evidence}" "retries=2"
assert_contains "could not transfer" "${evidence}" "could_not_transfer=2"
assert_contains "central download count ignores other hosts" "${evidence}" "downloading=4"
assert_contains "other-repository downloads are counted apart" "${evidence}" "downloading_other=1"
assert_contains "step evidence defaults to the runner scope" "${evidence}" "kind=step scope=runner"
assert_contains "central-only marker" "${evidence}" \
  "central_only=downloading,downloaded,jar_get,pom_get,metadata_get,prefixes_get,other_get"
if printf '%s\n' "${run_out}" | grep -q 'org/ezkey/hidden'; then
  echo "FAIL: org/ezkey path was reported as an external addition" >&2
  failures=$((failures + 1))
else
  echo "PASS: org/ezkey is not an external addition"
fi

# Writer gate.
decision() {
  env -u GH_TOKEN MAIN_TIP_SHA="${MAIN_TIP_SHA-abc}" ROLE="${1}" EVENT_NAME="${2}" REF="${3}" REPOSITORY="${4}" CACHE_HIT="${5}" \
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
assert_eq "merge group does not save" \
  "$(field "$(decision writer merge_group refs/heads/main mgagp/ezkey false off abc abc)" save)" \
  "false"
assert_eq "dispatch on main saves" \
  "$(field "$(decision writer workflow_dispatch refs/heads/main mgagp/ezkey false off abc "")" save)" \
  "true"
assert_eq "dispatch off main does not save" \
  "$(field "$(decision writer workflow_dispatch refs/heads/feature mgagp/ezkey false off abc "")" save)" \
  "false"
assert_eq "stale re-run (main moved on) does not save" \
  "$(field "$(MAIN_TIP_SHA=def decision writer workflow_dispatch refs/heads/main mgagp/ezkey false off abc "")" save)" \
  "false"
assert_eq "unknown main tip does not save" \
  "$(field "$(MAIN_TIP_SHA= decision writer schedule refs/heads/main mgagp/ezkey false off abc "")" save)" \
  "false"
assert_eq "tag ref does not save" \
  "$(field "$(decision writer push refs/tags/v0.3.0 mgagp/ezkey false off abc abc)" save)" \
  "false"

# Archive-size warning. The default ceiling is 1.2 GiB; the test hook lowers it.
small_warn="$(MAVEN_REPO="${repo}" bash "${SCRIPT}" prepare-save 2>&1 >/dev/null || true)"
if [[ "${small_warn}" == *"above 1.2 GiB"* ]]; then
  echo "FAIL: a small repository warned about archive size" >&2
  failures=$((failures + 1))
else
  echo "PASS: a small repository stays under the archive ceiling"
fi
large_warn="$(MAVEN_REPO="${repo}" MAVEN_ARCHIVE_LIMIT=1 bash "${SCRIPT}" prepare-save 2>&1 >/dev/null || true)"
assert_contains "archive ceiling warns" "${large_warn}" "above 1.2 GiB"

clean_out="$(MAVEN_REPO="${repo}" bash "${SCRIPT}" clean-archive)"
assert_contains "prepared archive is clean" "${clean_out}" "clean-archive count=0"
missing_out="$(MAVEN_REPO="${tmp}/no-such-repo" bash "${SCRIPT}" clean-archive)"
assert_contains "missing archive is a zero count" "${missing_out}" "clean-archive count=0 (no repository directory)"
dirty="${tmp}/dirty-m2"
mkdir -p "${dirty}/org/ezkey"
printf '%s\n' 'reactor' >"${dirty}/org/ezkey/a.jar"
set +e
dirty_out="$(MAVEN_REPO="${dirty}" bash "${SCRIPT}" clean-archive 2>&1)"
dirty_code=$?
set -e
if [[ "${dirty_code}" -eq 0 ]]; then
  echo "FAIL: a dirty archive was accepted" >&2
  failures=$((failures + 1))
else
  echo "PASS: a dirty archive is rejected"
fi
assert_contains "dirty archive names the count" "${dirty_out}" "clean-archive count=1"

# Workflow wiring. Three writer-guarded saves (runner, docker, jenkins). No pull-request
# docker-maven save. Readers have no cache: maven. ci-gate fails when cache_proof
# is not off.
ci_yml="${ROOT}/.github/workflows/ci.yml"
release_yml="${ROOT}/.github/workflows/release.yml"
dependabot_yml="${ROOT}/.github/workflows/dependabot-maven-licenses.yml"
submission_yml="${ROOT}/.github/workflows/maven-dependency-submission.yml"
wiring="$(
  awk '
    function classify() {
      if (!saw) return
      if (step ~ /maven-writer\.outputs\.save/ && step ~ /success\(\)/) guarded++
      else if (step ~ /docker-maven-/) docker++
      else other++
      saw = 0
    }
    /^      - name:/ { classify(); step = $0; next }
    /^        / { step = step "\n" $0 }
    /uses: actions\/cache\/save@/ { saw = 1 }
    END { classify(); printf "%d %d %d\n", guarded + 0, docker + 0, other + 0 }
  ' "${ci_yml}"
)"
assert_eq "three writer-guarded saves and no pull-request docker save" "${wiring}" "3 0 0"
if grep -q 'key: docker-maven-' "${ci_yml}"; then
  echo "FAIL: ci.yml still restores or saves a docker-maven- key" >&2
  failures=$((failures + 1))
else
  echo "PASS: ci.yml does not use a docker-maven- key"
fi
ha_smoke="$(awk '/^  ha-smoke:/{f=1} f && /^  [a-z0-9-]+:$/ && !/^  ha-smoke:/{exit} f' "${ci_yml}")"
if grep -q 'uses: actions/cache/save@' <<<"${ha_smoke}"; then
  echo "FAIL: ha-smoke still saves a cache" >&2
  failures=$((failures + 1))
else
  echo "PASS: ha-smoke does not save a cache"
fi
connectors_job="$(awk '/^  connectors:/{f=1} f && /^  [a-z0-9-]+:$/ && !/^  connectors:/{exit} f' "${ci_yml}")"
if grep -Fq 'needs: [changes]' <<<"$connectors_job" && ! grep -q 'needs.ha-smoke' <<<"$connectors_job"; then
  echo "PASS: connectors and ha-smoke warm independently"
else
  echo "FAIL: connectors still waits for ha-smoke" >&2
  failures=$((failures + 1))
fi
# Every job that pulls a Docker Hub image calls the docker-hub-mirror action (#1874); a job added
# or reordered without it brings the Docker Hub failures back.
for docker_job in backend maven-docker-cache ha-smoke ezkey-pam lightsail dart-sdk ezkey-jenkins connectors; do
  job_body="$(awk -v j="  ${docker_job}:" '$0 == j {f=1; next} f && /^  [a-z0-9-]+:$/ {exit} f' "${ci_yml}")"
  assert_contains "${docker_job} calls the Docker Hub mirror action" "${job_body}" "uses: ./.github/actions/docker-hub-mirror"
done

jenkins_job="$(awk '/^  ezkey-jenkins:/{f=1} f && /^  [a-z0-9-]+:$/ && !/^  ezkey-jenkins:/{exit} f' "${ci_yml}")"
if grep -q 'needs: \[changes\]$' <<<"${jenkins_job}" && ! grep -q 'needs\.\(ha-smoke\|connectors\|maven-docker-cache\)' <<<"${jenkins_job}"; then
  echo "PASS: jenkins no longer waits for the Docker warms (own cache family, #1874)"
else
  echo "FAIL: jenkins still waits for the Docker warms" >&2
  failures=$((failures + 1))
fi
assert_contains "jenkins freezes its own family key" "${jenkins_job}" "MAVEN_CACHE_FAMILY: jenkins"
assert_contains "jenkins mounts the restored repository" "${jenkins_job}" "EZKEY_JENKINS_M2_REPO: /home/runner/maven-jenkins/repository"
assert_contains "jenkins saves the path it restores" "${jenkins_job}" "path: /home/runner/maven-jenkins/repository"
assert_contains "jenkins decides through the writer gate" "${jenkins_job}" "ci-maven-cache.sh writer-decision"
if grep -q '!cancelled()' <<<"${connectors_job}" && grep -q '!cancelled()' <<<"${jenkins_job}" \
  && ! grep -q '^      always()' <<<"${connectors_job}" \
  && ! grep -q '^      always()' <<<"${jenkins_job}"; then
  echo "PASS: connectors and jenkins skip a cancelled run"
else
  echo "FAIL: connectors or jenkins still uses always() as its job condition" >&2
  failures=$((failures + 1))
fi
for dockerfile in \
  "${ROOT}/ezkey-connectors/ezkey-connector-mock/Dockerfile" \
  "${ROOT}/ezkey-connectors/ezkey-connector-smtp/Dockerfile"; do
  if grep -q 'maven.repo.local.tail' "${dockerfile}" && ! grep -q 'mvn-proxy -q' "${dockerfile}"; then
    echo "PASS: $(basename "$(dirname "${dockerfile}")") uses a read-only tail and is not quiet"
  else
    echo "FAIL: ${dockerfile} is missing the tail or still passes -q" >&2
    failures=$((failures + 1))
  fi
done
warm="${ROOT}/scripts/ci-warm-docker-maven-repo.sh"
if grep -q -- '-ntp' "${warm}"; then
  echo "FAIL: the warm script still passes -ntp" >&2
  failures=$((failures + 1))
else
  echo "PASS: the warm script does not pass -ntp"
fi
# A comment on the line after a continuation is part of that command, so the next line never runs.
if awk 'cont && $0 ~ /^[[:space:]]*#/ { bad = 1 } { cont = ($0 ~ /\\[[:space:]]*$/) } END { exit bad ? 1 : 0 }' "${warm}"; then
  echo "PASS: the warm script does not comment out a continued command"
else
  echo "FAIL: a comment follows a continued line in the warm script" >&2
  failures=$((failures + 1))
fi
assert_contains "warm retries a Central 429" "$(cat "${warm}")" "Central returned 429"
assert_contains "jenkins retries a Central 429" "$(cat "${ROOT}/ezkey-jenkins/scripts/ci-plugin-test.sh")" "Central returned 429"
assert_contains "warm resolves the mock connector" "$(cat "${warm}")" "ezkey-connector-mock/pom.xml"
assert_contains "warm resolves the smtp connector" "$(cat "${warm}")" "ezkey-connector-smtp/pom.xml"
if grep -q -- '--network=none' "${ROOT}/scripts/ci-connector-offline-build.sh"; then
  echo "PASS: the connector proof builds with no network"
else
  echo "FAIL: the connector proof does not pass --network=none" >&2
  failures=$((failures + 1))
fi
offline="${ROOT}/scripts/ci-connector-offline-build.sh"
cachebust_fixture="$(mktemp)"
cat >"${cachebust_fixture}" <<'EOF'
#18 [build 10/12] RUN echo "cachebust 99" && mvn
#18 CACHED
#20 [build 12/12] RUN echo "cachebust 99" && mvn
#20 CACHED
#18 [build 10/12] RUN echo "cachebust 99" && mvn
#18 CACHED
#20 [build 12/12] RUN echo "cachebust 99" && mvn
#20 CACHED
EOF
cached_n="$(bash "${offline}" count-executed "${cachebust_fixture}" 99)"
assert_eq "cached RUN headers do not count as execution" "${cached_n}" "0"
cat >"${cachebust_fixture}" <<'EOF'
#18 [build 10/12] RUN echo "cachebust 99" && mvn
#18 0.043 cachebust 99
#20 [build 12/12] RUN echo "cachebust 99" && mvn
#20 0.040 cachebust 99
#18 [build 10/12] RUN echo "cachebust 99" && mvn
#18 0.046 cachebust 99
#20 [build 12/12] RUN echo "cachebust 99" && mvn
#20 0.040 cachebust 99
EOF
executed_n="$(bash "${offline}" count-executed "${cachebust_fixture}" 99)"
assert_eq "timed cachebust stdout counts as execution" "${executed_n}" "4"
rm -f "${cachebust_fixture}"
if grep -q 'Maven does not retry' "${ROOT}/docs/DEVELOPMENT.md" "${warm}"; then
  echo "FAIL: a doc still says Maven does not retry a 429" >&2
  failures=$((failures + 1))
else
  echo "PASS: the 429 wording matches Maven Resolver retries"
fi
reader_cache="$(grep -E '^[^#]*cache: maven' "${ci_yml}" "${release_yml}" "${dependabot_yml}" || true)"
if [[ -n "${reader_cache}" ]]; then
  echo "FAIL: a reader workflow sets cache: maven" >&2
  echo "${reader_cache}" >&2
  failures=$((failures + 1))
else
  echo "PASS: reader workflows do not set cache: maven"
fi
if grep -E '^[^#]*cache: maven' "${submission_yml}" >/dev/null; then
  echo "PASS: dependency submission keeps its own setup-java cache"
else
  echo "FAIL: dependency submission lost its allow-listed cache: maven" >&2
  failures=$((failures + 1))
fi
if grep -q 'uses: actions/cache/save@' "${release_yml}" || grep -q 'uses: actions/cache/save@' "${dependabot_yml}"; then
  echo "FAIL: release or dependabot saves a cache" >&2
  failures=$((failures + 1))
else
  echo "PASS: release and dependabot do not save a cache"
fi
# GitHub reads an unquoted off, on, yes or no as a YAML 1.1 boolean: a no-input dispatch
# then carried "false", failed ci-gate and could not save (run 49819291352, #1829).
# The block ends at the next line indented six spaces or less (no awk interval: not every awk has it).
proof_input="$(awk '/^      cache_proof:/{f=1; next} f && NF && match($0, /^ */) && RLENGTH <= 6 {exit} f' "${ci_yml}")"
assert_contains "cache_proof default is the string off" "${proof_input}" "default: 'off'"
assert_contains "cache_proof lists the string off" "${proof_input}" "- 'off'"
yaml11_bool='^[[:space:]]*(default:|-)[[:space:]]+(y|Y|yes|Yes|YES|n|N|no|No|NO|on|On|ON|off|Off|OFF|true|True|TRUE|false|False|FALSE)([[:space:]]+#.*)?[[:space:]]*$'
if grep -Eq "${yaml11_bool}" <<<"${proof_input}"; then
  echo "FAIL: cache_proof has an unquoted YAML 1.1 boolean value" >&2
  failures=$((failures + 1))
else
  echo "PASS: cache_proof values are strings"
fi
changes_job="$(awk '/^  changes:/{f=1} f && /^  [a-z0-9-]+:$/ && !/^  changes:/{exit} f' "${ci_yml}")"
assert_contains "changes rejects an unlisted cache_proof" "${changes_job}" "is not one of off, cold, restore, format-fail, docker"
assert_contains "changes reads cache_proof from the environment" "${changes_job}" 'proof="${CACHE_PROOF}"'
# The input's options and the values the changes job accepts are one list written twice.
proof_options="$(sed -nE "s/^[[:space:]]*-[[:space:]]+'?([a-z-]+)'?([[:space:]]+#.*)?[[:space:]]*$/\1/p" <<<"${proof_input}" | sort)"
proof_case="$(awk '/case "\$\{event\}:\$\{proof\}" in/{f=1} f; f && /esac/{exit}' <<<"${changes_job}" \
  | grep -oE 'workflow_dispatch:[a-z][a-z-]*' | sed 's/^workflow_dispatch://' | sort)"
if [[ -n "${proof_options}" && "${proof_options}" == "${proof_case}" ]]; then
  echo "PASS: changes accepts exactly the cache_proof options"
else
  echo "FAIL: cache_proof options ($(tr '\n' ' ' <<<"${proof_options}")) differ from the changes case list ($(tr '\n' ' ' <<<"${proof_case}"))" >&2
  failures=$((failures + 1))
fi
gate="$(awk '/^  ci-gate:/{found=1} found{print} found && /^[^ ]/{if (!/^  ci-gate:/) exit}' "${ci_yml}")"
assert_contains "ci-gate rejects a proof" "${gate}" 'cache_proof=${proof} is not a release gate'
assert_contains "ci-gate treats only off as a real gate" "${gate}" '[[ -n "${proof}" && "${proof}" != "off" ]]'
assert_contains "ci-gate reads cache_proof from the environment" "${gate}" 'proof="${CACHE_PROOF}"'
if grep -q 'github.event_name == '"'"'workflow_dispatch'"'"' && '"'"'release'"'"'' "${release_yml}"; then
  echo "PASS: release evidence does not label the event as a proof mode"
else
  echo "FAIL: release.yml still labels the restore with the event name" >&2
  failures=$((failures + 1))
fi

# D4 requires every record, including secondary artifacts in the same file.
probe_restore() {
  GITHUB_EVENT_NAME=pull_request MAVEN_REPO="$work/probe" MAVEN_CACHE_KEY="$1" \
    MAVEN_CACHE_MATCHED="$1" MAVEN_CACHE_HIT=true bash "$SCRIPT" report-restore
}
mkdir -p "$work/probe/a"
marker="$work/probe/a/_remote.repositories"
printf "# comment\na.jar>central=\n" >"$marker"
assert_contains "central provenance" "$(probe_restore maven-backend-Linux-v1-a)" "files=1 entries=1 conflicts=0"
printf "a.pom>alias=\n" >>"$marker"
if probe_restore maven-docker-Linux-v1-a >/dev/null 2>&1; then
  echo "FAIL: mixed provenance" >&2
  failures=$((failures + 1))
fi
probe_restore maven-jenkins-Linux-v1-a >/dev/null

printf 'a.jar>central-8fac3ebd6edbaca3c794783fa38088af0aa128e7=\n' >"$marker"
GITHUB_ENV="$tmp/modes" probe_restore maven-docker-Linux-v1-a >/dev/null
assert_contains "Docker exact" "$(cat "$tmp/modes")" "EZKEY_MAVEN_DOCKER_OFFLINE=true"
printf 'bad.jar>central-deadbeef=\n' >>"$marker"
if probe_restore maven-backend-Linux-v1-a >/dev/null 2>&1; then
  echo "FAIL: unapproved Central suffix" >&2
  failures=$((failures + 1))
fi
if MAVEN_REPO="$work/probe" bash "$SCRIPT" prepare-save >/dev/null 2>&1; then
  echo "FAIL: writer accepted an unapproved origin" >&2
  failures=$((failures + 1))
fi
printf 'a.jar>central=\n' >"$marker"
# Restore classification.
restore_line() {
  MAVEN_CACHE_KEY="$1" MAVEN_CACHE_MATCHED="$2" MAVEN_CACHE_HIT="$3" MAVEN_CACHE_PROOF="$4" \
    MAVEN_REPO="$work/probe" \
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

if restore_line maven-backend-a maven-backend-b true off >/dev/null; then
  echo "FAIL: inconsistent exact hit" >&2
  failures=$((failures + 1))
fi
GITHUB_ENV="$tmp/modes" restore_line maven-backend-a maven-backend-b false off >/dev/null
assert_contains "fallback online" "$(cat "$tmp/modes")" "EZKEY_MAVEN_BACKEND_OFFLINE=false"
GITHUB_ENV="$tmp/modes" restore_line maven-backend-a maven-backend-a true off >/dev/null
assert_contains "backend exact" "$(cat "$tmp/modes")" "EZKEY_MAVEN_BACKEND_OFFLINE=true"
if EZKEY_MAVEN_BACKEND_OFFLINE=true TEST_STATUS=1 TEST_LOG="Cannot access Central in offline mode" bash "$SCRIPT" run incomplete -- mvn test >"$tmp/failure"; then
  echo "FAIL: incomplete exact cache passed" >&2
  failures=$((failures + 1))
fi
assert_contains "recovery" "$(cat "$tmp/failure")" "Bump vN in scripts/ci-maven-cache.sh, then dispatch CI on main"
assert_eq "no online retry" "$(wc -l <"$RUNNER_TEMP/invocations")" 1
assert_contains "offline mirror" "$(cat "$RUNNER_TEMP/invocations")" "ci-maven-settings.xml -o"
if EZKEY_MAVEN_BACKEND_OFFLINE=true TEST_LOG="GET request to https://repo.example/" bash "$SCRIPT" run traffic -- mvn test >/dev/null; then
  echo "FAIL: exact hit with traffic passed" >&2
  failures=$((failures + 1))
fi
EZKEY_MAVEN_BACKEND_OFFLINE=false bash "$SCRIPT" run fallback -- mvn test >/dev/null
assert_eq "mirror on miss" "$(tail -1 "$RUNNER_TEMP/invocations")" "args=-s $ROOT/scripts/ci-maven-settings.xml"

# Docker and backend may have opposite results in the same connectors job.
cat >"$tmp/bin/docker" <<'STUB'
#!/usr/bin/env bash
echo "$*" >>"$RUNNER_TEMP/docker-args"
STUB
chmod +x "$tmp/bin/docker"
EZKEY_MAVEN_DOCKER_OFFLINE=true EZKEY_MAVEN_BACKEND_OFFLINE=false \
  bash "$warm" "$tmp/docker-m2" >/dev/null
assert_eq "each warm invocation isolated" "$(grep -c -- '--network none .*mvn -B -s /src/scripts/ci-maven-settings.xml -o ' "$RUNNER_TEMP/docker-args")" 5
EZKEY_MAVEN_DOCKER_OFFLINE=false EZKEY_MAVEN_BACKEND_OFFLINE=true \
  bash "$SCRIPT" run connectors-host -- bash -c 'echo "#56 8.401 [WARNING] Could not transfer metadata /.meta/prefixes.txt from/to MavenFeed: HTTP Status: 429"; mvn test' >"$tmp/mixed"
assert_contains "BuildKit counted separately" "$(cat "$tmp/mixed")" "offline=true requests=0 job_requests=0 image_requests=1"
assert_contains "connector inherits backend mode" "$(tail -1 "$RUNNER_TEMP/invocations")" "ci-maven-settings.xml -o"
GITHUB_ENV="$tmp/job" EZKEY_MAVEN_REQUESTS=4 TEST_LOG="Downloading from central: https://example.org" \
  bash "$SCRIPT" run count -- mvn test >/dev/null
assert_contains "job total" "$(cat "$tmp/job")" "EZKEY_MAVEN_REQUESTS=5"
GITHUB_WORKFLOW_REF=mgagp/ezkey/.github/workflows/release.yml@refs/tags/test GITHUB_ENV="$tmp/release" \
  probe_restore maven-backend-a >/dev/null
[[ ! -s "$tmp/release" ]] || failures=$((failures + 1))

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

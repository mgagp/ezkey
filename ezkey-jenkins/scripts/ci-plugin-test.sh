#!/usr/bin/env bash
# CI entrypoint: build SDK + run ezkey-lab-auth mvn test in Docker (Temurin 21).
# Host needs Docker only. Path-filtered from .github/workflows/ci.yml (ezkey-jenkins/**).
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
REPO_ROOT="$(cd "${ROOT}/.." && pwd)"
# shellcheck source=lib/docker-plugin-build.sh
source "${ROOT}/scripts/lib/docker-plugin-build.sh"
IMAGE="$(ezkey_jenkins_pinned_maven_image "${ROOT}/docker/Dockerfile.plugin-build")"
VOLUME="${EZKEY_JENKINS_M2_VOLUME:-ezkey-jenkins-m2}"
# CI sets EZKEY_JENKINS_M2_REPO to a host directory that actions/cache restores and
# saves (family maven-jenkins, #1874). Locally the named volume stays the default.
M2_REPO_DIR="${EZKEY_JENKINS_M2_REPO:-}"

if ! command -v docker >/dev/null 2>&1; then
  echo "Docker is required for ezkey-jenkins plugin tests." >&2
  exit 1
fi

if [[ -n "${M2_REPO_DIR}" ]]; then
  mkdir -p "${M2_REPO_DIR}"
  HOST_M2="${M2_REPO_DIR}"
  if command -v cygpath >/dev/null 2>&1; then
    HOST_M2="$(cygpath -w "${M2_REPO_DIR}")"
  fi
  M2_MOUNT="${HOST_M2}:/root/.m2/repository"
  M2_LABEL="repository ${M2_REPO_DIR}"
else
  docker volume create "${VOLUME}" >/dev/null
  M2_MOUNT="${VOLUME}:/root/.m2"
  M2_LABEL="volume ${VOLUME}"
fi
echo "ezkey-jenkins plugin tests with ${IMAGE} (${M2_LABEL}, host network for JenkinsRule) ..."
# Host network: JenkinsRule Jetty bind is unreliable under Docker bridge port mapping.
# Git Bash rewrites a container path like /src unless MSYS_NO_PATHCONV is set for this
# command only. The host mount must stay a Windows path so Docker Desktop can open it.
HOST_SRC="${REPO_ROOT}"
if command -v cygpath >/dev/null 2>&1; then
  HOST_SRC="$(cygpath -w "${REPO_ROOT}")"
fi
# The parent POM resolve shares the runner IP with the Docker warm. Maven Resolver retries
# a 429, and the invocation still fails once those attempts are spent, so retry that case
# only (#1829).
attempt=1
max_attempts=4
while true; do
  attempt_log="$(mktemp)"
  if MSYS_NO_PATHCONV=1 docker run --rm \
    --network host \
    -v "${HOST_SRC}:/src" \
    -v "${M2_MOUNT}" \
    -w /src \
    -e JAVA_TOOL_OPTIONS="-Djava.net.preferIPv4Stack=true" \
    "${IMAGE}" \
    bash -lc '
    set -euo pipefail
    mvn -B -pl ezkey-sdk/java -am package -DskipTests \
      -Dlicense.skipAggregateAddThirdParty=true \
      -Dlicense.skipAddThirdParty=true \
      -Dspotless.check.skip=true \
      -Dcheckstyle.skip=true
    test -f ezkey-sdk/java/target/ezkey-sdk-0.3.0-SNAPSHOT.jar
    mvn -B install:install-file \
      -DgroupId=org.ezkey \
      -DartifactId=ezkey-sdk \
      -Dversion=0.3.0-SNAPSHOT \
      -Dpackaging=jar \
      -Dfile=ezkey-sdk/java/target/ezkey-sdk-0.3.0-SNAPSHOT.jar \
      -DpomFile=ezkey-jenkins/maven/ezkey-sdk-standalone.pom
    mvn -B -f ezkey-jenkins/ezkey-lab-auth/pom.xml -s ezkey-jenkins/maven-settings.xml test
  ' 2>&1 | tee "${attempt_log}"; then
    rm -f "${attempt_log}"
    break
  fi
  if [[ "${attempt}" -ge "${max_attempts}" ]] || ! grep -Eq 'status code: 429|status 429|Too Many Requests \(429\)|HTTP Status: 429' "${attempt_log}"; then
    rm -f "${attempt_log}"
    exit 1
  fi
  rm -f "${attempt_log}"
  echo "==> Central returned 429; pausing $((attempt * 20))s before retry ${attempt} of $((max_attempts - 1))"
  sleep $((attempt * 20))
  attempt=$((attempt + 1))
done
echo "ezkey-jenkins plugin tests OK"

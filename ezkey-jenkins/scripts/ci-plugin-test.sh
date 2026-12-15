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

if ! command -v docker >/dev/null 2>&1; then
  echo "Docker is required for ezkey-jenkins plugin tests." >&2
  exit 1
fi

docker volume create "${VOLUME}" >/dev/null
echo "ezkey-jenkins plugin tests with ${IMAGE} (volume ${VOLUME}, host network for JenkinsRule) ..."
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
    -v "${VOLUME}:/root/.m2" \
    -w /src \
    -e JAVA_TOOL_OPTIONS="-Djava.net.preferIPv4Stack=true" \
    "${IMAGE}" \
    bash -lc '
    set -euo pipefail
    mvn -pl ezkey-sdk/java -am package -DskipTests -q \
      -Dlicense.skipAggregateAddThirdParty=true \
      -Dlicense.skipAddThirdParty=true \
      -Dspotless.check.skip=true \
      -Dcheckstyle.skip=true
    test -f ezkey-sdk/java/target/ezkey-sdk-0.3.0-SNAPSHOT.jar
    mvn install:install-file \
      -DgroupId=org.ezkey \
      -DartifactId=ezkey-sdk \
      -Dversion=0.3.0-SNAPSHOT \
      -Dpackaging=jar \
      -Dfile=ezkey-sdk/java/target/ezkey-sdk-0.3.0-SNAPSHOT.jar \
      -DpomFile=ezkey-jenkins/maven/ezkey-sdk-standalone.pom \
      -q
    mvn -f ezkey-jenkins/ezkey-lab-auth/pom.xml -s ezkey-jenkins/maven-settings.xml test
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

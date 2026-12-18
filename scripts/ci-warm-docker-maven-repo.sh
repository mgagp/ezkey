#!/usr/bin/env bash
#
# CI: resolve on the runner the same Maven set the image build needs, before the images are built.
#
# Why (#1820): the BuildKit Maven cache is seeded from the repository the `backend` job restored. That
# job never needed everything the image build resolves: `dependency:go-offline` also fetches the plugins
# declared only in pluginManagement (clean, deploy, site, spotbugs, pmd, rewrite…) since
# maven-dependency-plugin 3.11.0, and `clean package` needs the clean plugin. A seed built from the
# backend repository therefore misses them, and the image build fetches them from Maven Central, from
# a shared GitHub runner IP that Central throttles (HTTP 429, #1475, #1819). The Dockerfile tolerates a
# failing go-offline (`|| true`), which hides the first failure and lets `clean package` fail later.
#
# This script runs that exact go-offline once, sequentially, and fails loudly if it cannot. The caller
# caches the result under an exact key, so the downloads happen once per POM / Dockerfile change, not
# once per run and per image.
#
# - Same Maven as the image: it runs in the Dockerfile's `AS build` image (not the runner's Maven,
#   whose core can resolve different plugin transitives), as the runner user so file ownership
#   stays usable by the cache step.
# - The module list is read from docker/Dockerfile (go-offline and package steps, which must agree),
#   so there is one owner. The connector images are not in that list: each is built alone
#   with -f, so this script also resolves mock and SMTP the way their Dockerfiles do (#1829).
# - Our own org/ezkey artifacts are removed from the repository first: the image build compiles them
#   in its reactor and the seed strips them, so the offline proof must not lean on them.
# - The offline `clean package` proof (the set is complete) runs only when WARM_PROVE_OFFLINE=true,
#   i.e. on a cache miss; on an exact hit nothing new was resolved and it would only recompile.
#
# Usage (repo root): WARM_PROVE_OFFLINE=true bash scripts/ci-warm-docker-maven-repo.sh [repository-dir]
#   repository-dir defaults to ~/.m2/repository
#
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "${ROOT}"
REPO_DIR="${1:-${HOME}/.m2/repository}"
DOCKERFILE=docker/Dockerfile

# Value of the -pl option on the RUN step whose command line matches $1 (the option is on a
# continuation line after the goal).
modules_of() {
  awk -v goal="$1" '
    index($0, goal) { f = 1 }
    f { for (i = 1; i <= NF; i++) if ($i == "-pl") { print $(i + 1); exit } }
  ' "${DOCKERFILE}"
}

OFFLINE_MODULES="$(modules_of 'dependency:go-offline')"
PACKAGE_MODULES="$(modules_of 'clean package')"
if [[ -z "${OFFLINE_MODULES}" || -z "${PACKAGE_MODULES}" ]]; then
  echo "::error::Could not read the -pl module list of the go-offline / package steps in ${DOCKERFILE}." >&2
  exit 1
fi
if [[ "${OFFLINE_MODULES}" != "${PACKAGE_MODULES}" ]]; then
  echo "::error::The go-offline and package steps of ${DOCKERFILE} use different -pl lists; the warm step would not prove the build's set." >&2
  exit 1
fi

BASE_IMAGE="$(awk '/^FROM .* AS build$/ { print $2; exit }' "${DOCKERFILE}")"
if [[ -z "${BASE_IMAGE}" ]]; then
  echo "::error::Could not find the 'AS build' stage in ${DOCKERFILE}." >&2
  exit 1
fi

mkdir -p "${REPO_DIR}"
rm -rf "${REPO_DIR}/org/ezkey"

# Maven of the image, runner user, repository mounted at /m2. Maven writes target/ into the checkout.
# Transfer progress stays on so CI can count Central downloads (#1829).
# Maven Resolver already retries a 429 (three further attempts by default). When those
# are spent the invocation still fails. ha-smoke and connectors both cold-warm on a pull
# request, so the shared runner IP stays throttled. Retry that case only.
central_throttled() {
  grep -Eq 'status code: 429|status 429|Too Many Requests \(429\)|HTTP Status: 429' "$1"
}

mvn_in_image() {
  local attempt=1
  local max_attempts=4
  local attempt_log
  local -a network=() options=()
  if [[ -v EZKEY_MAVEN_DOCKER_OFFLINE ]]; then
    options=(-s /src/scripts/ci-maven-settings.xml)
    if [[ "$EZKEY_MAVEN_DOCKER_OFFLINE" == true ]]; then
      network=(--network none)
      options+=(-o)
      max_attempts=1
    fi
  fi
  while true; do
    attempt_log="$(mktemp)"
    if docker run --rm "${network[@]}" --user "$(id -u):$(id -g)" -e HOME=/tmp \
      -v "${ROOT}:/src" -v "${REPO_DIR}:/m2" -w /src "${BASE_IMAGE}" \
      mvn -B "${options[@]}" -Dmaven.repo.local=/m2 "$@" 2>&1 | tee "${attempt_log}"; then
      rm -f "${attempt_log}"
      return 0
    fi
    if [[ "${attempt}" -ge "${max_attempts}" ]] || ! central_throttled "${attempt_log}"; then
      rm -f "${attempt_log}"
      return 1
    fi
    rm -f "${attempt_log}"
    echo "==> Central returned 429; pausing $((attempt * 20))s before retry ${attempt} of $((max_attempts - 1))"
    sleep $((attempt * 20))
    attempt=$((attempt + 1))
  done
}

echo "==> Resolving the image build's Maven set with ${BASE_IMAGE##*/} (modules: ${OFFLINE_MODULES})"
mvn_in_image dependency:go-offline -Pno-checkstyle -pl "${OFFLINE_MODULES}" -am

# Connector Dockerfiles install the parent and checkstyle-config into a stage-local
# repository, then go-offline. Resolve that third-party set into this repository.
echo "==> Resolving connector image Maven sets (mock, smtp)"
mvn_in_image -N -DskipTests install
mvn_in_image -f checkstyle-config/pom.xml -DskipTests install
mvn_in_image -Pno-checkstyle -f ezkey-connectors/ezkey-connector-mock/pom.xml dependency:go-offline
mvn_in_image -Pno-checkstyle -f ezkey-connectors/ezkey-connector-smtp/pom.xml dependency:go-offline

if [[ "${WARM_PROVE_OFFLINE:-false}" == "true" ]]; then
  # Proof that the set is complete: the Dockerfile's `clean package` must find everything offline
  # (it would otherwise fail later, inside a parallel image build, on a 429).
  echo "==> Offline check: clean package must resolve from the repository alone"
  mvn_in_image -o clean package -DskipTests -Pno-checkstyle -pl "${PACKAGE_MODULES}" -am
  echo "==> Offline check: connector packages must resolve from the repository alone"
  mvn_in_image -o -N -DskipTests install
  mvn_in_image -o -f checkstyle-config/pom.xml -DskipTests install
  mvn_in_image -o -Pno-checkstyle -DskipTests -f ezkey-connectors/ezkey-connector-mock/pom.xml package
  mvn_in_image -o -Pno-checkstyle -DskipTests -f ezkey-connectors/ezkey-connector-smtp/pom.xml package
  rm -rf "${REPO_DIR}/org/ezkey"
fi
echo "==> Maven set ready: $(du -sh "${REPO_DIR}" | cut -f1)"

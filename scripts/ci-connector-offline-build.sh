#!/usr/bin/env bash
#
# CI: build the mock and SMTP connector images with no network after the BuildKit
# Maven cache has been seeded (#1829).
#
# Base images are pulled first. --network=none then applies to the build, so a
# Maven download fails the job. CACHEBUST forces the Maven RUN to execute instead
# of coming from the layer cache. A local `docker build` without this script, and
# without a seed, still has a network and an empty tail.
#
# Usage (repo root): bash scripts/ci-connector-offline-build.sh
#
set -euo pipefail

# BuildKit plain progress prints the RUN instruction, with the expanded cachebust,
# even when that step is CACHED. Four of those headers meet a threshold of 4 and
# hide the cached case. Only the timed stdout is the command actually running:
# "#18 0.043 cachebust <bust>" (#1829).
count_executed_cachebust() {
  local log="$1"
  local bust="$2"
  grep -Ec "^#[0-9]+ [0-9]+([.][0-9]+)? cachebust ${bust}$" "${log}" || true
}

if [[ "${1:-}" == "count-executed" ]]; then
  count_executed_cachebust "${2:?}" "${3:?}"
  exit 0
fi

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "${ROOT}"

MOCK_DF=ezkey-connectors/ezkey-connector-mock/Dockerfile
SMTP_DF=ezkey-connectors/ezkey-connector-smtp/Dockerfile
bust="${CACHEBUST:-$(date +%s)-$$}"
tmp="${RUNNER_TEMP:-/tmp}"
log="${tmp}/connector-offline-build.log"
: >"${log}"

mapfile -t images < <(awk '/^FROM / { print $2 }' "${MOCK_DF}" "${SMTP_DF}" | sort -u)
if [[ "${#images[@]}" -eq 0 ]]; then
  echo "::error::No FROM images in the connector Dockerfiles." >&2
  exit 1
fi
for image in "${images[@]}"; do
  echo "==> Pulling base image ${image}"
  docker pull "${image}"
done

build_one() {
  local dockerfile="$1"
  local name="$2"
  echo "==> ${name}: docker build --network=none cachebust=${bust}"
  docker buildx build --progress=plain --network=none --load \
    --build-arg "CACHEBUST=${bust}" \
    -f "${dockerfile}" -t "ezkey-ci-offline-${name}:local" .
}

set +e
{
  set -e
  build_one "${MOCK_DF}" mock
  build_one "${SMTP_DF}" smtp
} 2>&1 | tee "${log}"
status="${PIPESTATUS[0]}"
set -e

downloading="$(grep -c 'Downloading from central:' "${log}" || true)"
jar_get="$(grep -c 'Downloading from central: .*\.jar' "${log}" || true)"
pom_get="$(grep -c 'Downloading from central: .*\.pom' "${log}" || true)"
executed="$(count_executed_cachebust "${log}" "${bust}")"
echo "EVIDENCE kind=step scope=docker step=connector-offline-build status=${status} downloading=${downloading} jar_get=${jar_get} pom_get=${pom_get} executed=${executed}"

if [[ "${status}" -ne 0 ]]; then
  echo "::error::connector image build failed with --network=none (status ${status}) (#1829)." >&2
  exit "${status}"
fi
# Each image echoes cachebust from the go-offline RUN and the package RUN.
# RUN headers are not counted: a fully cached build prints four of them and no stdout.
if [[ "${executed}" -lt 4 ]]; then
  echo "::error::Maven RUN did not execute in both images (cachebust stdout lines=${executed}, want 4). A CACHED layer does not prove the seed (#1829)." >&2
  exit 1
fi
if [[ "${jar_get}" -ne 0 || "${pom_get}" -ne 0 ]]; then
  echo "::error::connector image build downloaded artifacts with a seeded cache (jar_get=${jar_get} pom_get=${pom_get}) (#1829)." >&2
  exit 1
fi

docker image rm "ezkey-ci-offline-mock:local" "ezkey-ci-offline-smtp:local" >/dev/null 2>&1 || true
echo "==> Connector images built with --network=none and no Central jar or pom download"

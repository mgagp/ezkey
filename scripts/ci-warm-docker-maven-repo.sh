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
# This script runs that exact go-offline once, sequentially, on the runner, and fails loudly if it
# cannot. The caller caches the result under an exact key (hash of the POMs), so the downloads happen
# once per POM change, not once per run and per image.
#
# The module list is read from docker/Dockerfile (the go-offline step), so there is one owner.
#
# Usage (repo root): bash scripts/ci-warm-docker-maven-repo.sh
#
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "${ROOT}"

MODULES="$(awk '/dependency:go-offline/ { f = 1 } f && /-pl / { for (i = 1; i <= NF; i++) if ($i == "-pl") { print $(i + 1); exit } }' docker/Dockerfile)"
if [[ -z "${MODULES}" ]]; then
  echo "::error::Could not read the -pl module list of the go-offline step in docker/Dockerfile." >&2
  exit 1
fi

echo "==> Resolving the image build's Maven set on the runner (modules: ${MODULES})"
mvn -B -ntp dependency:go-offline -Pno-checkstyle -pl "${MODULES}" -am

# The Dockerfile's `clean package` must find everything offline: this is the proof that the set
# is complete (it would otherwise fail later, inside a parallel image build, on a 429).
echo "==> Offline check: clean package must resolve from the repository alone"
mvn -B -ntp -o clean package -DskipTests -Pno-checkstyle -pl "${MODULES}" -am
echo "==> Maven set complete: $(du -sh "${HOME}/.m2/repository" | cut -f1)"

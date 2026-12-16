#!/usr/bin/env bash
# Assemble the Docker build context of the release images from the attested release JARs (#1853).
#
# Usage: ./scripts/release/image-context.sh <version> <dist-dir> <context-dir>
#   <version>      release version, as in the JAR names (X.Y.Z or X.Y.Z-alpha.N)
#   <dist-dir>     the Release workflow's dist/ (ezkey-<module>-<version>.jar, checksums checked by the caller)
#   <context-dir>  new, empty directory; receives jars/, docker/build-ca.sh and <module>/config
#
# The images then build with: docker build -f docker/Dockerfile --build-arg JAR_SOURCE=release-jars
# --target <service> <context-dir>. No Maven runs: the image carries the very JAR the attestation covers.
set -euo pipefail

if [[ $# -ne 3 ]]; then
  echo "usage: $0 <version> <dist-dir> <context-dir>" >&2
  exit 2
fi
version="$1"
dist="$2"
ctx="$3"

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
modules=(ezkey-migration ezkey-admin-api ezkey-auth-api ezkey-integration-api)
with_config=(ezkey-admin-api ezkey-auth-api ezkey-integration-api)

if [[ -e "$ctx" ]] && [[ -n "$(ls -A "$ctx")" ]]; then
  echo "error: ${ctx} is not empty" >&2
  exit 1
fi
mkdir -p "${ctx}/jars"

for module in "${modules[@]}"; do
  jar="${dist}/${module}-${version}.jar"
  if [[ ! -s "$jar" ]]; then
    echo "error: missing ${jar}" >&2
    exit 1
  fi
  cp "$jar" "${ctx}/jars/"
done
for module in "${with_config[@]}"; do
  mkdir -p "${ctx}/${module}"
  cp -R "${ROOT}/${module}/config" "${ctx}/${module}/config"
done
# Optional egress-CA helper that the runtime stages bind-mount (a no-op without the build_ca secret).
mkdir -p "${ctx}/docker"
cp "${ROOT}/docker/build-ca.sh" "${ctx}/docker/"
echo "OK: release image context in ${ctx}"

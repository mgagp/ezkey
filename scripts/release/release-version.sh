#!/usr/bin/env bash
# Resolve and check a product release tag against the parent POM (#1211 step 3).
#
# Usage: ./scripts/release/release-version.sh <tag>
#   <tag>  annotated product tag: vX.Y.Z or vX.Y.Z-alpha.N (VERSIONING_AND_DEPLOY_TRACEABILITY.md)
#
# Prints, one per line (GITHUB_OUTPUT format):
#   version=X.Y.Z[-alpha.N]   release version, without the leading v
#   changelist=[-alpha.N]     value for mvn -Dchangelist= (empty for a plain release)
#
# Fails when the tag grammar is wrong or when X.Y.Z differs from the parent POM <revision>:
# the release is built from the tagged tree, so the tag must name the train that tree carries.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
# shellcheck source=../lib/product-version.sh
source "${ROOT}/scripts/lib/product-version.sh"

tag="${1:-}"
if [[ -z "${tag}" ]]; then
  echo "usage: $0 <tag>" >&2
  exit 2
fi

if [[ ! "${tag}" =~ ^v(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)(-alpha\.(0|[1-9][0-9]*))?$ ]]; then
  echo "error: tag '${tag}' is not a product tag (vX.Y.Z or vX.Y.Z-alpha.N)" >&2
  exit 1
fi

core="${BASH_REMATCH[1]}.${BASH_REMATCH[2]}.${BASH_REMATCH[3]}"
suffix="${BASH_REMATCH[4]}"

IFS=$'\t' read -r revision _changelist < <(ezkey_read_pom_ci_versions "${ROOT}/pom.xml")
revision="${revision//$'\r'/}"
if [[ "${core}" != "${revision}" ]]; then
  echo "error: tag ${tag} names ${core}, but the tagged parent POM <revision> is ${revision}" >&2
  exit 1
fi

echo "version=${core}${suffix}"
echo "changelist=${suffix}"

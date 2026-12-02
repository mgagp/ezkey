#!/usr/bin/env bash
# List commits that touch ezkey_mobile/ between two SHAs (read-only inventory helper).
#
# Usage (from repo root or ezkey_mobile/):
#   ./ezkey_mobile/scripts/list-mobile-changes.sh <from-sha> <to-sha>
#   ./scripts/list-mobile-changes.sh <from-sha> <to-sha>
#
# Prints `git log --oneline <from>..<to> -- ezkey_mobile` so merged PR subjects
# that touched the mobile tree are easy to scan when drafting Play release notes.
# See docs/MOBILE_PLAY_PUBLISHING.md § Release notes.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/../.." && pwd)"

usage() {
  sed -n '2,12p' "$0"
}

if [[ $# -ne 2 ]]; then
  usage >&2
  exit 1
fi

FROM_SHA="$1"
TO_SHA="$2"

cd "${REPO_ROOT}"
git rev-parse --verify "${FROM_SHA}^{commit}" >/dev/null
git rev-parse --verify "${TO_SHA}^{commit}" >/dev/null
git log --oneline "${FROM_SHA}..${TO_SHA}" -- ezkey_mobile

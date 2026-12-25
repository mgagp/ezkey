#!/usr/bin/env bash
# Compare the regenerated root THIRD-PARTY.txt (working tree) with the committed one (HEAD). Fail when
# a component or a license changed; a version-only change passes, and the release PR refreshes it.
# With --strict (release workflow), any difference fails: a shipped JAR lists exact versions.
#
# Run after: mvn -Plicenses generate-resources. Tests: check-third-party-drift.test.sh
set -euo pipefail

FILE=THIRD-PARTY.txt
# "(licenses) Name (group:artifact:version - url)" -> "(licenses) Name (group:artifact)"
normalize() { tr -d '\r' | sed -E 's/\(([^():[:space:]]+:[^():[:space:]]+):[^()[:space:]]+ - .*\)$/(\1)/'; }

cd "$(git rev-parse --show-toplevel)"
if git diff --quiet HEAD -- "$FILE"; then
  echo "$FILE is fresh."
  exit 0
fi
if [[ "${1:-}" != "--strict" ]] && diff <(git show "HEAD:$FILE" | normalize) <(normalize <"$FILE"); then
  echo "$FILE: only versions or links moved. Accepted here; the release PR refreshes the file."
  exit 0
fi
git --no-pager diff HEAD -- "$FILE"
echo "::error::$FILE drifted. Regenerate with: mvn -Plicenses generate-resources"
exit 1
